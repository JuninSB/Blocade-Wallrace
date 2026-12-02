# Wallrace

Standalone C++20 analysis engine for standard two-player Quoridor positions, as used in Blocade Classic. It implements the published board rules independently.

## Build and run

From this directory in an MSVC developer shell with CMake 3.25 or newer:

```powershell
cmake -S . -B build -A x64
cmake --build build --config Release
ctest --test-dir build -C Release --output-on-failure
.\build\Release\wallrace.exe
```

On Linux, configure with `cmake -S . -B build -DCMAKE_BUILD_TYPE=Release`, build with `cmake --build build`, and run `./build/wallrace`.

## Commands

| Command | Effect |
| --- | --- |
| `board` | Show the pawns, walls, and turn. |
| `new` | Return to the opening position. |
| `position start e2 e8 d4h` | Replay a sequence from the opening position. |
| `play e2` | Play a legal move for the current side. |
| `go 8 700` | Analyze up to eight plies with a 700 ms target. |
| `autoplay b` | Automatically answer on B's turn in this session. |
| `autoplay off` | Disable automatic replies. |
| `quit` | Exit. |

A starts at e1 and races to rank 9. B starts at e9 and races to rank 1. Walls are anchored at the upper-left square of a 2×2 block. For example, `d4h` blocks d4–d3 and e4–e3. `d4v` blocks d4–e4 and d3–e3. Replay commands are applied only if every move is legal. With autoplay enabled, loading or resetting a position triggers one reply if it is the engine's turn.

The search uses iterative deepening, negamax with alpha-beta pruning, and a transposition table. Breadth-first search checks wall legality and estimates both routes. The engine reports the best result from its last completed depth. At depth zero it returns a legal move ordered by its static evaluation. Scores are from the current player's perspective and are neither probabilities nor guarantees of perfect play.

CLI autoplay operates on its local board. Moves can be entered from a game record using `position start`. The Android integration is under `android/blocade` and its verification status is recorded in `android/contexto.md`.

## APK findings

The Android bundle uses Hermes bytecode version 99. Targeted decompilation and disassembly identified these functions in the extracted build:

| Function | Observed behavior |
| --- | --- |
| `legalMoveTargets` (20420) | Tests steps against walls and handles occupied squares with straight jumps or diagonal sidesteps. |
| `wallFits` (20424) | Checks the 0–7 anchor bounds and existing walls for overlaps or crossings. |
| `canPlaceWall` (20425) | Checks the wall reserve and verifies that both players keep a route to their goal. |
| `candidateWalls` (20444) | Uses the opponent's shortest path to select nearby wall candidates and checks them with `canPlaceWall`. |

These findings cover Classic move generation and parts of wall selection. The engine searches the legal moves independently and does not reuse the APK's source or assets.
