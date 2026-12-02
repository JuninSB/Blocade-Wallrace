#include "engine.hpp"
#include <algorithm>
#include <cmath>
#include <deque>
#include <unordered_map>

namespace wallrace {
namespace {
constexpr std::array<int, 4> dr{-1, 0, 1, 0};
constexpr std::array<int, 4> dc{0, 1, 0, -1};
constexpr std::array<int, 2> goal{0, 8};
constexpr int infinity = 32000;
constexpr int win = 30000;

int neighbor(int square, int direction) {
    const int row = square / 9 + dr[direction];
    const int col = square % 9 + dc[direction];
    return row >= 0 && row < 9 && col >= 0 && col < 9 ? 9 * row + col : -1;
}

void block(Position& p, int cell, int direction) {
    p.blocked[cell] |= 1u << direction;
    p.blocked[neighbor(cell, direction)] |= 1u << ((direction + 2) % 4);
}

int estimate(const Position& p, int player) {
    const int opponent = 1 - player;
    return 100 * (p.distance(opponent) - p.distance(player))
         + 16 * (p.reserve[player] - p.reserve[opponent]);
}

struct Option {
    Move move;
    Position next;
    int order;
};

std::vector<Option> options(const Position& p, std::optional<Move> preferred) {
    std::vector<Option> moves;
    moves.reserve(p.reserve[p.turn] ? 132 : 5);
    const int base = estimate(p, p.turn);
    const auto add = [&](Move move) {
        if (auto next = p.after(move)) {
            int rank = next->finished() ? win : estimate(*next, p.turn) - base;
            if (move.kind == Kind::pawn) rank += 30;
            if (preferred == move) rank += 2 * win;
            moves.push_back({move, *next, rank});
        }
    };
    for (const auto move : p.pawn_moves()) add(move);
    if (p.reserve[p.turn]) {
        for (int row = 0; row < 8; ++row) {
            for (int col = 0; col < 8; ++col) {
                add({Kind::horizontal, row, col});
                add({Kind::vertical, row, col});
            }
        }
    }
    std::stable_sort(moves.begin(), moves.end(), [](const Option& a, const Option& b) {
        return a.order > b.order;
    });
    return moves;
}

struct Key {
    std::array<std::uint64_t, 2> walls;
    int state;
    bool operator==(const Key&) const = default;
};

struct Hash {
    std::size_t operator()(const Key& key) const {
        auto mix = [](std::uint64_t value) {
            value = (value ^ (value >> 30)) * 0xbf58476d1ce4e5b9ULL;
            value = (value ^ (value >> 27)) * 0x94d049bb133111ebULL;
            return value ^ (value >> 31);
        };
        return static_cast<std::size_t>(mix(key.walls[0]) ^
            mix(key.walls[1] + 0x9e3779b97f4a7c15ULL) ^ mix(key.state));
    }
};

enum class Bound { exact, lower, upper };
struct Entry { int depth, score; Bound bound; Move move; };
struct Timeout {};

class Search {
public:
    std::chrono::steady_clock::time_point stop;
    std::uint64_t nodes = 0;
    std::unordered_map<Key, Entry, Hash> table;

    int run(const Position& p, int depth, int ply, int alpha, int beta) {
        if (std::chrono::steady_clock::now() >= stop) throw Timeout{};
        ++nodes;
        if (p.finished()) return ply - win;
        if (!depth) {
            for (const auto move : p.pawn_moves()) {
                if (move.row == goal[p.turn]) return win - ply - 1;
            }
            return estimate(p, p.turn);
        }
        const int state = (((((ply * 2 + p.turn) * 11 + p.reserve[0]) * 11
                          + p.reserve[1]) * 81 + p.pawns[0]) * 81 + p.pawns[1]);
        const Key key{p.walls, state};
        std::optional<Move> preferred;
        if (const auto it = table.find(key); it != table.end()) {
            const auto& entry = it->second;
            preferred = entry.move;
            if (entry.depth >= depth && (entry.bound == Bound::exact ||
                (entry.bound == Bound::lower && entry.score >= beta) ||
                (entry.bound == Bound::upper && entry.score <= alpha))) return entry.score;
        }

        const int original_alpha = alpha;
        int best = -infinity;
        const auto choices = options(p, preferred);
        if (choices.empty()) return 0;
        Move best_move = choices.front().move;
        for (const auto& option : choices) {
            const int score = -run(option.next, depth - 1, ply + 1, -beta, -alpha);
            if (score > best) {
                best = score;
                best_move = option.move;
            }
            alpha = std::max(alpha, score);
            if (alpha >= beta || best == win - ply - 1) break;
        }
        if (table.size() < 200000) {
            Bound bound = Bound::exact;
            if (best <= original_alpha) bound = Bound::upper;
            else if (best >= beta) bound = Bound::lower;
            table.insert_or_assign(key, Entry{depth, best, bound, best_move});
        }
        return best;
    }
};

// Resolve only forced outcomes on the fixed board; unresolved cycles stay unknown.
std::optional<Analysis> solve_without_walls(const Position& position,
        std::chrono::steady_clock::time_point stop) {
    constexpr int states = 81 * 81 * 2;
    struct Node {
        std::vector<int> next, previous;
        int outcome = 0, distance = 0, remaining = 0, longest = 0;
        bool seen = false;
    };
    std::vector<Node> graph(states);
    const auto id = [](int a, int b, int turn) { return (a * 81 + b) * 2 + turn; };
    const int root = id(position.pawns[0], position.pawns[1], position.turn);
    graph[root].seen = true;
    std::vector<int> reachable{root};
    std::deque<int> resolved;
    for (std::size_t index = 0; index < reachable.size(); ++index) {
        if ((index & 127u) == 0 && std::chrono::steady_clock::now() >= stop) return std::nullopt;
        const int current = reachable[index];
        Position p = position;
        p.turn = current % 2;
        const int squares = current / 2;
        p.pawns = {squares / 81, squares % 81};
        const auto moves = p.pawn_moves();
        if (std::any_of(moves.begin(), moves.end(), [&](Move m) { return m.row == goal[p.turn]; })) {
            graph[current].outcome = 1;
            graph[current].distance = 1;
            resolved.push_back(current);
            continue;
        }
        for (const auto move : moves) {
            auto pawns = p.pawns;
            pawns[p.turn] = move.row * 9 + move.col;
            const int child = id(pawns[0], pawns[1], 1 - p.turn);
            graph[current].next.push_back(child);
            graph[child].previous.push_back(current);
            if (!graph[child].seen) {
                graph[child].seen = true;
                reachable.push_back(child);
            }
        }
        graph[current].remaining = static_cast<int>(graph[current].next.size());
    }
    while (!resolved.empty()) {
        if (std::chrono::steady_clock::now() >= stop) return std::nullopt;
        const int current = resolved.front();
        resolved.pop_front();
        for (const int parent : graph[current].previous) {
            auto& node = graph[parent];
            if (node.outcome) continue;
            if (graph[current].outcome < 0) {
                node.outcome = 1;
                node.distance = graph[current].distance + 1;
                resolved.push_back(parent);
            } else {
                node.longest = std::max(node.longest, graph[current].distance);
                if (--node.remaining == 0) {
                    node.outcome = -1;
                    node.distance = node.longest + 1;
                    resolved.push_back(parent);
                }
            }
        }
    }
    if (!graph[root].outcome) return std::nullopt;
    for (const auto move : position.pawn_moves()) {
        if (move.row == goal[position.turn]) return Analysis{move, 1, win - 1, reachable.size()};
        auto pawns = position.pawns;
        pawns[position.turn] = move.row * 9 + move.col;
        const auto& child = graph[id(pawns[0], pawns[1], 1 - position.turn)];
        if (child.outcome == -graph[root].outcome && child.distance + 1 == graph[root].distance) {
            const int score = graph[root].outcome * (win - std::min(graph[root].distance, 1000));
            return Analysis{move, graph[root].distance, score, reachable.size()};
        }
    }
    return std::nullopt;
}
}

bool Position::finished() const {
    return pawns[0] / 9 == goal[0] || pawns[1] / 9 == goal[1];
}

bool Position::open(int square, int direction) const {
    return neighbor(square, direction) >= 0 && !(blocked[square] & (1u << direction));
}

int Position::distance(int player) const {
    std::array<int, 81> distances;
    distances.fill(-1);
    std::array<int, 81> queue{};
    int head = 0, tail = 0;
    const int start = pawns[player];
    queue[tail++] = start;
    distances[start] = 0;
    while (head < tail) {
        const int cell = queue[head++];
        if (cell / 9 == goal[player]) return distances[cell];
        for (int direction = 0; direction < 4; ++direction) {
            if (!open(cell, direction)) continue;
            const int next = neighbor(cell, direction);
            if (distances[next] != -1) continue;
            distances[next] = distances[cell] + 1;
            queue[tail++] = next;
        }
    }
    return -1;
}

std::vector<Move> Position::pawn_moves() const {
    std::vector<Move> moves;
    if (finished()) return moves;
    const int from = pawns[turn];
    const int opponent = pawns[1 - turn];
    const auto add = [&](int to) { moves.push_back({Kind::pawn, to / 9, to % 9}); };
    for (int direction = 0; direction < 4; ++direction) {
        if (!open(from, direction)) continue;
        const int next = neighbor(from, direction);
        if (next != opponent) {
            add(next);
        } else if (open(opponent, direction)) {
            add(neighbor(opponent, direction));
        } else {
            for (const int side : {(direction + 1) % 4, (direction + 3) % 4}) {
                if (open(opponent, side)) add(neighbor(opponent, side));
            }
        }
    }
    return moves;
}

bool Position::has_wall(int axis, int row, int col) const {
    return row >= 0 && row < 8 && col >= 0 && col < 8 &&
           (walls[axis] & (std::uint64_t{1} << (8 * row + col)));
}

std::optional<Position> Position::after(Move move) const {
    if (finished()) return std::nullopt;
    Position next = *this;
    next.turn = 1 - turn;
    if (move.kind == Kind::pawn) {
        const auto legal = pawn_moves();
        if (std::find(legal.begin(), legal.end(), move) == legal.end()) return std::nullopt;
        next.pawns[turn] = 9 * move.row + move.col;
        return next;
    }
    const auto [kind, row, col] = move;
    if (!reserve[turn] || row < 0 || row >= 8 || col < 0 || col >= 8) return std::nullopt;
    if (has_wall(0, row, col) || has_wall(1, row, col)) return std::nullopt;
    const int cell = 9 * row + col;
    if (kind == Kind::horizontal) {
        if (has_wall(0, row, col - 1) || has_wall(0, row, col + 1)) return std::nullopt;
        block(next, cell, 2);
        block(next, cell + 1, 2);
    } else {
        if (has_wall(1, row - 1, col) || has_wall(1, row + 1, col)) return std::nullopt;
        block(next, cell, 1);
        block(next, cell + 9, 1);
    }
    if (next.distance(0) < 0 || next.distance(1) < 0) return std::nullopt;
    next.walls[kind == Kind::horizontal ? 0 : 1] |= std::uint64_t{1} << (8 * row + col);
    --next.reserve[turn];
    return next;
}

std::optional<Analysis> analyze(const Position& p, int depth, std::chrono::milliseconds budget,
                                std::optional<int> previous_square) {
    if (p.finished()) return std::nullopt;
    Search search;
    search.stop = std::chrono::steady_clock::now() + budget;
    if (p.reserve[0] == 0 && p.reserve[1] == 0) {
        if (auto solved = solve_without_walls(p, search.stop)) return solved;
    }
    auto root = options(p, {});
    if (root.empty()) return std::nullopt;
    const int start_distance = p.distance(p.turn);
    const auto root_adjustment = [&](const Option& option) {
        if (option.move.kind != Kind::pawn) return 0;
        int value = 12 * (start_distance - option.next.distance(p.turn));
        if (previous_square && option.move.row * 9 + option.move.col == *previous_square)
            value -= 30;
        return value;
    };
    std::stable_sort(root.begin(), root.end(), [&](const Option& a, const Option& b) {
        return a.order + root_adjustment(a) > b.order + root_adjustment(b);
    });
    Analysis result{root.front().move, 0, -estimate(root.front().next, 1 - p.turn), 0};
    if (root.front().next.finished()) return Analysis{root.front().move, 1, win - 1, 0};
    try {
        for (int current = 1; current <= std::clamp(depth, 1, 12); ++current) {
            const auto preferred = std::find_if(root.begin(), root.end(), [&](const Option& option) {
                return option.move == result.best;
            });
            std::rotate(root.begin(), preferred, preferred + 1);
            constexpr int scale = 128;
            int score = -infinity * scale;
            int best_raw = -infinity;
            Move best = result.best;
            for (const auto& option : root) {
                const int adjustment = root_adjustment(option);
                const int dividend = score - adjustment;
                const int threshold = std::clamp(dividend / scale -
                    (dividend < 0 && dividend % scale != 0 ? 1 : 0), -infinity, infinity);
                int raw = -search.run(option.next, current - 1, 1, -infinity, -threshold);
                if (raw == threshold && raw * scale + adjustment > score)
                    raw = -search.run(option.next, current - 1, 1, -infinity, infinity);
                const int value = raw * scale + adjustment;
                if (value > score) {
                    best = option.move;
                    score = value;
                    best_raw = raw;
                }
            }
            result = {best, current, best_raw, search.nodes};
            if (std::abs(best_raw) >= win - current) break;
        }
    } catch (const Timeout&) {
        // Keep the last fully searched iteration.
    }
    result.nodes = search.nodes;
    return result;
}

std::optional<Move> parse(std::string_view token) {
    if (token.size() < 2 || token.size() > 3 ||
        token[0] < 'a' || token[0] > 'i' || token[1] < '1' || token[1] > '9') return {};
    Kind kind = Kind::pawn;
    if (token.size() == 3) {
        if (token[2] == 'h') kind = Kind::horizontal;
        else if (token[2] == 'v') kind = Kind::vertical;
        else return {};
    }
    return Move{kind, '9' - token[1], token[0] - 'a'};
}

std::string notation(Move move) {
    std::string text{static_cast<char>('a' + move.col), static_cast<char>('9' - move.row)};
    if (move.kind == Kind::horizontal) text += 'h';
    if (move.kind == Kind::vertical) text += 'v';
    return text;
}
}
