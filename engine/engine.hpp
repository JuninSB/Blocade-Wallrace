#pragma once
#include <array>
#include <chrono>
#include <cstdint>
#include <optional>
#include <string>
#include <string_view>
#include <vector>

namespace wallrace {
enum class Kind { pawn, horizontal, vertical };

struct Move {
    Kind kind;
    int row, col;
    bool operator==(const Move&) const = default;
};

struct Position {
    std::array<int, 2> pawns{76, 4};
    std::array<int, 2> reserve{10, 10};
    std::array<std::uint64_t, 2> walls{};
    std::array<unsigned, 81> blocked{};
    int turn = 0;

    [[nodiscard]] bool finished() const;
    [[nodiscard]] bool open(int square, int direction) const;
    [[nodiscard]] int distance(int player) const;
    [[nodiscard]] std::vector<Move> pawn_moves() const;
    [[nodiscard]] bool has_wall(int axis, int row, int col) const;
    [[nodiscard]] std::optional<Position> after(Move move) const;
};

struct Analysis {
    Move best;
    int depth;
    int score;
    std::uint64_t nodes;
};
std::optional<Analysis> analyze(const Position& position, int depth,
                                std::chrono::milliseconds budget,
                                std::optional<int> previous_square = std::nullopt);
std::optional<Move> parse(std::string_view token);
std::string notation(Move move);
}
