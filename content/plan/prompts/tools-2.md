Write eight more ready screens with a control for the Alphy content base. The result is one pull request to `main` of this repository.

Follow `content/plan/prompts/tools-1.md` in each point: the context, what to read first, what makes a good screen, the steps, the limits, and the form of the pull request. This file gives only the changes.

## The changes

- The branch is `content/tools-2`.
- The pull request has the title "Add eight more ready screens with a control".
- The screens are the table below. They come from the study of what a child can do. Read the record of each tool in `content/plan/depth/tools.json` first: it says what the model draws slowly or wrongly today.
- Read `kit/README.md` for the motion of a scene too (the play line). The ramp needs it.
- The id of each screen is in the table. Three screens are not in the folder `math`.

## The screens

| Id | Template | What the child changes, and what the screen shows | Topics |
| --- | --- | --- | --- |
| `math.tools.dice_faces` | `scene`, slider 1 to 6 | A large dice face with its dots in the pattern of a real dice, and the number in digits. Beside it the same count stands as a row of dots. | `numbers.counting-to-10`, `numbers.subitize`, `numbers.number-bonds` |
| `math.tools.hundred_square` | `scene`, slider 1 to 100 | A square of ten rows with the numbers 1 to 100. The number of the slider has a strong mark. The numbers ten less and ten more have a soft mark. | `numbers.numbers-to-100` |
| `math.tools.bar_model` | `scene`, slider 1 to 9 | One long bar for the whole, which is 10, over two bars for its parts. The slider moves the cut, and each bar shows its number. | `numbers.word-problems-early` |
| `math.tools.array` | `scene`, choice of four sizes | Dots in rows and columns: 2 by 3, 3 by 4, 4 by 5, and 5 by 6. One row and one column have a mark, with the count of the rows, the count in a row, and the count of all dots. | `numbers.equal-groups` |
| `math.tools.jug` | `scene`, slider | A measuring jug with marks and a number at each mark. The water follows the slider, and its level stands at a mark. | `numbers.measuring` |
| `world.tools.ramp` | `scene`, choice of a low, a middle, and a high ramp | A ramp with a car at its top. The play line lets the car roll. The car stops farther from a higher ramp. | `world.push-pull`, `world.explore-why` |
| `people.tools.compass` | `scene`, choice of four directions | A compass rose with north, east, south, and west. The needle turns to the choice. A house, a tree, a lake, and a hill stand at the four sides as kit shapes. | `people.local-maps` |
| `people.tools.feelings_scale` | `scene`, slider of five steps | A round face of kit shapes and a level bar of five steps beside it. The slider moves the level from calm to a very strong feeling. The mouth and the brows of the face follow it. | `feelings.emotions-words` |

## Notes

- `hundred_square`: if 100 numbers pass the budget of one reply, show the row of the number with the row above it and the row under it.
- `feelings_scale`: no step blames the child. The say line names the strength of the feeling, not a good or a bad child.
- `ramp`: the three distances must differ clearly, and their order must be right.
- A screen that the templates of today cannot make stays `planned`. Name it in the pull request, and say what is missing.
