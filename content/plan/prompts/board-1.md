Make the first lessons of chess and checkers for the Alphy content base: a board, the pieces, and nine ready screens. The result is one pull request to `main` of this repository, for the look of the owner.

## Context

Alphy is an Android app with a voice mode for children of 3 to 10 years. The folder `content/` is its base of ready pictures, sounds, and ready screens. The base has nothing for a board game. The owner wants chess and checkers.
This stage makes lessons: how each piece moves. A task where the child taps a square, and a game that two people play, are not in this stage. They need code that the owner has not decided.
You change no app code and no kit code.

## The branch

- Start a new branch `content/board-1` from `origin/main`. Use a worktree of your own.
- Before you open your pull request, fetch. If `main` moved, rebase your branch on `origin/main` and run both build commands again. Do not merge a generated file by hand.

## Read first

- `AGENTS.md`.
- `content/GUIDE.md`: the entry, a vector picture with `layers`, the sections "Planned screens" and "Screen files".
- `kit/README.md`, the section "The library": the format of the layers of a vector picture. Two vector entries are the models: `content/entries/math/figures/square_grid/` and `content/entries/math/figures/cube/`.
- `content/plan/more/board.json`: the boards, the pieces, why they are vector entries, how they fit a scene, and the nine screens.
- `content/plan/topics.json`, the topic `numbers.board-games`.
- `content/plan/prompts/ready-screens-1.md`: what makes a good ready screen, the build, and the look check.

## Part 1: the board and the pieces (vector entries, no paid call)

1. Two boards in `content/entries/games/boards/`: `games.boards.board_8x8` and `games.boards.board_5x5`, a part of a board for a lesson. `board.json` plans the board as a picture of an image model. Make both boards as vector entries: this stage has no paid call. Light and dark squares in calm colors of wood, with a thin frame. No letter and no digit on a board.
2. Twelve chess pieces in `content/entries/games/chess/`: the king, the queen, the rook, the bishop, the knight, and the pawn, each in a light and in a dark form. Two checkers in `content/entries/games/checkers/`: a light one and a dark one, and the king of each as a checker with a ring.
3. Each piece is a flat shape with a clear outline, in the form that a chess diagram of a book uses. A piece must read at the size of one square of the board of 8 by 8 on a phone: the knight by its head, the rook by its top, the bishop by its cut, the queen and the king by their crowns. The light pieces need a dark edge, and the dark pieces need a light edge, so both read on a light and on a dark square and in both themes.
4. Each entry has its names, its line, and its words in Russian and English, `topics` `numbers.board_games`, and `ages` from 7 to 10.
5. Look at each piece on a light square and on a dark square, at the size of a square of both boards.

## Part 2: nine ready screens

Write the nine screens of `board.json` by the guide, each with a block for `ru` and one for `en`.

- A lesson shows a part of a board of 5 by 5 with one piece and a soft mark on each square that the piece can reach. A piece on a full board is too small for a lesson.
- The steps or the choice move the piece or change the piece. Each step changes the picture clearly.
- Each rule is right. Check it before you write it: the knight moves in the form of the letter L and jumps over pieces; the pawn moves one square forward, two from its first row, and takes one square to the side and forward; a checker moves on the dark squares, takes by a jump, and becomes a king on the last row.
- The rules of checkers differ by country: a take backward, and how far a king moves. The lessons of this stage show only what the Russian and the English rules share. Name each difference in the pull request, and leave it out of the screens.
- The say line of a step is one short sentence of at most 90 characters. The voice says the name of a square only inside a sentence, and the board has no names of squares.
- The screen of the grid of nine squares uses the template `predict`: the child picks the square where a cross makes a row of three, and the run lights the row.
- A screen stays inside the cap of the shapes of a scene. The board is one picture, the piece is one picture, and each mark is one shape.

## Steps

1. Write the entries and the screen files.
2. Run `bun content/build.js` and correct each fault that it prints. A screen that its template cannot make stays `planned`, with the fault in the pull request.
3. The look check of the guide, on an emulator: each screen at the phone size and the fold size, in Russian and in English, in the light and the dark theme, with each step or choice selected one time. Look at each capture. Put the captures of the phone in Russian on one contact sheet and attach it.
4. Checks at the end, one time each: `bun content/build.js`, `bun content/build.js --check`, `bun kit/build.js`, `bun test kit/test`, and on the emulator `StageReadyScreenTest`. Each must pass.

## Limits

- No paid call.
- Change only `content/entries/games/`, `content/index/`, `app/src/main/assets/content/`, and the files that `bun kit/build.js` writes. Change no code, no test, no prompt text, and no file of `content/plan/`. If the build limits the names of the first folder of an entry, stop and report it.
- Do not add a capture or a file of `evidence/` to Git.
- Write each commit message in the imperative form and in sentence case, with no attribution line.

## The pull request

Open one pull request to `main` with the title "Add the first lessons of chess and checkers". Its text gives:

- The entries with their status, and each one that stays `planned` with its reason.
- For each screen: its steps or its choice, and the rule that it shows.
- Each rule that differs by country, and what you left out.
- The contact sheet, and the size of a piece on a square of the board of 8 by 8 on the phone.
- The last line of each check.

A reviewer answers with one fix list as a comment. Correct that list in the same pull request.
