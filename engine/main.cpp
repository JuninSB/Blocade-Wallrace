#include "engine.hpp"
#include <charconv>
#include <iostream>
#include <sstream>

namespace {
using namespace wallrace;
using namespace std::chrono_literals;

void board(const Position& p) {
    for (int row = 0; row < 9; ++row) {
        std::cout << 9 - row << "  ";
        for (int col = 0; col < 9; ++col) {
            const int cell = 9 * row + col;
            std::cout << (p.pawns[0] == cell ? 'A' : p.pawns[1] == cell ? 'B' : '.');
            if (col < 8) std::cout << (p.open(cell, 1) ? "   " : " | ");
        }
        std::cout << '\n';
        if (row == 8) break;
        std::cout << "   ";
        for (int col = 0; col < 9; ++col) {
            std::cout << (p.open(9 * row + col, 2) ? " " : "-");
            if (col < 8) std::cout << "   ";
        }
        std::cout << '\n';
    }
    std::cout << "   a   b   c   d   e   f   g   h   i\n"
              << "walls A " << p.reserve[0] << " B " << p.reserve[1] << '\n';
    if (p.finished()) std::cout << "winner " << (p.turn == 0 ? 'B' : 'A') << '\n';
    else std::cout << "turn " << (p.turn == 0 ? 'A' : 'B') << '\n';
}

bool number(std::string_view token, int& result, int min, int max) {
    const auto [end, error] = std::from_chars(token.data(), token.data() + token.size(), result);
    return error == std::errc{} && end == token.data() + token.size() &&
           result >= min && result <= max;
}

bool play(Position& p, std::string_view token) {
    const auto move = parse(token);
    if (!move) return false;
    const auto next = p.after(*move);
    if (!next) return false;
    p = *next;
    return true;
}

int check() {
    const auto require = [](bool condition, std::string_view name) {
        if (!condition) std::cerr << "FAIL " << name << '\n';
        return condition;
    };
    const auto legal = [](const Position& p, std::string_view token) {
        return p.after(*parse(token)).has_value();
    };

    Position initial;
    int count = 0;
    for (int r = 0; r < 8; ++r) {
        for (int c = 0; c < 8; ++c) {
            for (auto k : {Kind::horizontal, Kind::vertical}) if (initial.after({k, r, c})) ++count;
        }
    }
    bool ok = require(count == 128 && initial.pawn_moves().size() == 3 &&
                      initial.distance(0) == 8 && initial.distance(1) == 8, "starting position");

    Position p;
    p.pawns = {49, 40};
    ok &= require(legal(p, "e6") && !legal(p, "d5"), "straight jump takes priority");
    p.turn = 1;
    ok &= require(play(p, "e6h"), "wall behind pawn");
    ok &= require(!legal(p, "e6") && legal(p, "d5") && legal(p, "f5"), "diagonal jump");
    ok &= require(!legal(p, "d6h") && !legal(p, "e6v") && legal(p, "c6h"),
                  "overlap, crossing, and abutting walls");
    p = {};
    p.pawns = {9, 0};
    ok &= require(legal(p, "b9"), "board edge diagonal");
    p = {};
    p.pawns[0] = 72;
    ok &= require(play(p, "a2h") && !legal(p, "b2v") && !legal(p, "a2v") &&
                  legal(p, "b3v"), "wall geometry");
    p = {};
    p.pawns[0] = 72;
    ok &= require(play(p, "a2h") && !legal(p, "b2h") && !legal(p, "b2v") &&
                  !legal(p, "b1v"), "overlap and bounds");
    p = {};
    p.pawns[0] = 72;
    ok &= require(play(p, "a2v") && !legal(p, "a2h") && !legal(p, "a3v") &&
                  !legal(p, "a1h"), "wall conflicts and anchor boundary");
    p = {};
    p.pawns[0] = 72;
    ok &= require(play(p, "a2h") && legal(p, "b3v") && !legal(p, "b2v"), "trapped corner");
    p = {};
    p.pawns = {13, 67};
    const auto victory = analyze(p, 3, 500ms);
    ok &= require(victory && notation(victory->best) == "e9" && victory->score == 29999,
                  "take immediate win");
    const auto opening = analyze(initial, 2, 5000ms);
    ok &= require(opening && opening->depth == 2 && initial.after(opening->best),
                  "complete search and return a legal move");
    p = {};
    p.reserve = {0, 0};
    p.pawns = {22, 40};
    const auto race = analyze(p, 1, 15000ms);
    ok &= require(race && race->score > 29000 && race->depth > 1 &&
                  p.after(race->best) && p.after(race->best)->distance(0) < p.distance(0),
                  "solve a forced pawn race beyond search horizon");
    p.pawns = {22, 67};
    const auto loss = analyze(p, 1, 15000ms);
    ok &= require(loss && loss->score < -29000 && p.after(loss->best),
                  "recognize unavoidable immediate counter-win");
    p = {};
    p.pawns = {13, 67};
    const auto repeat_win = analyze(p, 3, 5000ms, 4);
    ok &= require(repeat_win && notation(repeat_win->best) == "e9", "never avoid immediate win");
    const auto check_routes = [&](const Position& board) {
        std::array<Route, 2> routes{};
        for (int player = 0; player < 2; ++player)
            routes[player].distance = board.distance(player, &routes[player]);
        for (int row = 0; row < 8; ++row) {
            for (int col = 0; col < 8; ++col) {
                for (auto kind : {Kind::horizontal, Kind::vertical}) {
                    std::array<int, 2> normal{}, cached{};
                    const Move wall{kind, row, col};
                    const bool a = board.after(wall, &normal).has_value();
                    const bool b = board.after(wall, &cached, &routes).has_value();
                    if (a != b || (a && normal != cached)) return false;
                }
            }
        }
        return true;
    };
    Position detour;
    play(detour, "d5h");
    play(detour, "f3h");
    play(detour, "f5h");
    ok &= require(check_routes(initial) && check_routes(detour), "cached wall routes match fresh BFS");
    Position tactic;
    bool setup = play(tactic, "d9v") && play(tactic, "e9v") && play(tactic, "e4h");
    tactic.pawns = {22, 3};
    tactic.turn = 0;
    const auto forced = analyze(tactic, 1, 5000ms);
    ok &= require(setup && forced && notation(forced->best) == "e8" && forced->score == 29997,
                  "prefer forced win in three plies over tempting wall");
    auto after_advance = tactic.after(*parse("e8"));
    if (after_advance) {
        const auto wins_after = [&](Move reply) {
            const auto next = after_advance->after(reply);
            if (!next) return true;
            const auto finish = next->after(*parse("e9"));
            return finish && finish->finished();
        };
        for (const auto reply : after_advance->pawn_moves())
            ok &= require(wins_after(reply), "forced win survives pawn reply");
        for (int row = 0; row < 8; ++row)
            for (int col = 0; col < 8; ++col)
                for (auto kind : {Kind::horizontal, Kind::vertical})
                    ok &= require(wins_after({kind, row, col}), "forced win survives wall reply");
    }
    if (ok) std::cout << "checks passed\n";
    return ok ? 0 : 1;
}
}

int main(int argc, char** argv) {
    if (argc == 2 && std::string_view{argv[1]} == "--check") return check();
    if (argc != 1) {
        std::cerr << "usage: wallrace [--check]\n";
        return 2;
    }

    Position position;
    int autoplay = -1;
    const auto search = [&](int depth, std::chrono::milliseconds budget, bool apply) {
        const auto result = analyze(position, depth, budget);
        if (!result) {
            std::cout << "bestmove none\n";
            return;
        }
        std::cout << "info depth " << result->depth << " score " << result->score
                  << " nodes " << result->nodes << "\nbestmove " << notation(result->best) << '\n';
        if (apply) {
            position = *position.after(result->best);
            board(position);
        }
    };

    std::cout << "Wallrace. Type help for commands.\n" << std::flush;
    for (std::string line; std::getline(std::cin, line); std::cout << std::flush) {
        std::istringstream input(line);
        std::string command, arg, extra;
        if (!(input >> command)) continue;
        if (command == "quit") break;
        if (command == "help") {
            std::cout << "board | new | position start [moves...] | play e2 | go [depth] [ms]\n"
                         "autoplay a|b|off | quit\n"
                         "Wall examples: d4h spans d4/e4 below rank 4; d4v spans d4/d3 at column d's right.\n";
        } else if (command == "board") {
            board(position);
        } else if (command == "new") {
            position = {};
            board(position);
        } else if (command == "position") {
            if (!(input >> arg) || arg != "start") {
                std::cout << "error expected position start [moves...]\n";
                continue;
            }
            Position candidate;
            bool valid = true;
            while (input >> arg) {
                if (play(candidate, arg)) continue;
                std::cout << "error illegal move " << arg << '\n';
                valid = false;
                break;
            }
            if (!valid) continue;
            position = candidate;
            board(position);
        } else if (command == "play") {
            if (!(input >> arg) || input >> extra || !play(position, arg)) {
                std::cout << "error illegal move\n";
                continue;
            }
            board(position);
        } else if (command == "go") {
            int depth = 8, ms = 700;
            if ((input >> arg && !number(arg, depth, 1, 12)) ||
                (input >> arg && !number(arg, ms, 1, 60000)) || input >> extra) {
                std::cout << "error expected go [depth 1-12] [time 1-60000 ms]\n";
                continue;
            }
            search(depth, std::chrono::milliseconds(ms), false);
            continue;
        } else if (command == "autoplay") {
            if (!(input >> arg) || (arg != "a" && arg != "b" && arg != "off") || input >> extra) {
                std::cout << "error expected autoplay a|b|off\n";
                continue;
            }
            autoplay = arg == "off" ? -1 : (arg == "a" ? 0 : 1);
            std::cout << "autoplay " << arg << '\n';
        } else {
            std::cout << "error unknown command\n";
            continue;
        }
        if (!position.finished() && position.turn == autoplay) search(8, 700ms, true);
    }
}
