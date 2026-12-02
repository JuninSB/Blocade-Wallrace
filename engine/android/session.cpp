#include "../engine.hpp"
#include <iostream>
#include <sstream>

using namespace wallrace;

namespace {
class Session {
public:
    void request(const std::string& line) {
        std::istringstream input(line);
        std::string command, token, extra;
        unsigned expected = 0;
        input >> command;
        if (command == "state" && !(input >> extra)) return reply("ok");
        if (command == "reset" && !(input >> extra)) {
            position = {};
            ++revision;
            return reply("ok");
        }
        if (command == "snapshot") {
            int turn, row0, col0, row1, col1, reserve0, reserve1, count;
            if (!(input >> turn >> row0 >> col0 >> row1 >> col1 >> reserve0 >> reserve1 >> count) ||
                turn < 0 || turn > 1 || row0 < 0 || row0 > 8 || col0 < 0 || col0 > 8 ||
                row1 < 0 || row1 > 8 || col1 < 0 || col1 > 8 ||
                (row0 == row1 && col0 == col1) || reserve0 < 0 || reserve0 > 10 ||
                reserve1 < 0 || reserve1 > 10 || count < 0 || count > 20 ||
                count != 20 - reserve0 - reserve1) return reply("invalid");
            Position snapshot;
            snapshot.pawns = {row0 * 9 + col0, row1 * 9 + col1};
            if (snapshot.finished()) return reply("finished");
            for (int i = 0; i < count; ++i) {
                int row, col;
                char orientation;
                if (!(input >> row >> col >> orientation) ||
                    (orientation != 'h' && orientation != 'v')) return reply("invalid");
                snapshot.turn = 0;
                snapshot.reserve[0] = 10;
                auto next = snapshot.after({orientation == 'h' ? Kind::horizontal : Kind::vertical,
                                            row, col});
                if (!next) return reply("invalid");
                snapshot = *next;
            }
            if (input >> extra) return reply("invalid");
            snapshot.reserve = {reserve0, reserve1};
            snapshot.turn = turn;
            position = snapshot;
            ++revision;
            return reply("ok");
        }
        if (!(input >> expected)) return reply("invalid");
        if (expected != revision) return reply("stale");
        if (command == "move" && input >> token && !(input >> extra)) {
            const auto parsed = parse(token);
            if (!parsed) return reply("invalid");
            const auto next = position.after(*parsed);
            if (!next) return reply("illegal");
            position = *next;
            ++revision;
            return reply("ok", token);
        }
        if (command == "suggest" || command == "ponder") {
            int depth = 6, milliseconds = 450;
            std::optional<int> previous_square;
            input >> std::ws;
            if (!input.eof()) {
                if (!(input >> depth >> milliseconds) || depth < 1 || depth > 12 ||
                    milliseconds < 1 || milliseconds > (command == "ponder" ? 120000 : 10000)) return reply("invalid");
                if (input >> extra) {
                    int row, col;
                    if (extra != "avoid" || !(input >> row >> col) ||
                        row < 0 || row > 8 || col < 0 || col > 8 || (input >> extra))
                        return reply("invalid");
                    previous_square = row * 9 + col;
                }
            }
            const auto progress = [&](const Analysis& result) {
                if (command == "ponder") reply("info", notation(result.best), result.depth);
            };
            const auto choice = analyze(position, depth, std::chrono::milliseconds{milliseconds}, previous_square, progress);
            return choice ? reply("ok", notation(choice->best), choice->depth) : reply("finished");
        }
        reply("invalid");
    }

private:
    Position position;
    unsigned revision = 0;

    void reply(std::string_view status, std::string_view move = "-", int depth = 0) const {
        std::cout << status << '	' << revision << '	' << position.turn << '	'
                  << (position.finished() ? 1 - position.turn : -1) << '	'
                  << position.reserve[0] << '	' << position.reserve[1] << '	'
                  << move << '	' << depth << '	';
        for (int row = 0; row < 9; ++row) {
            for (int col = 0; col < 9; ++col) {
                const int cell = row * 9 + col;
                std::cout << (position.pawns[0] == cell ? 'A' : position.pawns[1] == cell ? 'B' : '.');
                if (col != 8) std::cout << (position.open(cell, 1) ? ' ' : '|');
            }
            if (row == 8) break;
            std::cout << '/';
            for (int col = 0; col < 9; ++col) {
                std::cout << (position.open(row * 9 + col, 2) ? ' ' : '-');
                if (col != 8) std::cout << ' ';
            }
            std::cout << '/';
        }
        std::cout << '\n' << std::flush;
    }
};
}

int main() {
    Session session;
    for (std::string line; std::getline(std::cin, line);) session.request(line);
}
