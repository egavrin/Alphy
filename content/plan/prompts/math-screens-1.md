Write five ready screens of simple notation and graphs for ages 7 to 10. The result is one pull request to `main` of this repository.

Follow `content/plan/prompts/tools-1.md` in each point: the context, what to read first, what makes a good screen, the steps, the limits, and the form of the pull request. This file gives only the changes.

## The changes

- The branch is `content/math-screens-1`.
- The pull request has the title "Add ready screens of fractions, squares, a pie chart, and a line of points".
- Read `content/plan/more/math.json` first: the forms that the topics to age 10 need, and what draws each one today. Read the element `formula` in `kit/README.md` and in `kit/src/elements.js`: it stacks a fraction with `frac{a}{b}` and raises a power with `^`.
- `ages`: from the first age of the topic in `content/plan/topics.json` to 10.

## The rule of the owner for this band

A child gets simple notation only. No screen of this stage shows a formula with letters, a root, a power above a square except the powers of ten, or a graph of a function. They are for older children.

## The screens

| Id | Template | What the child changes, and what the screen shows | Topics |
| --- | --- | --- | --- |
| `math.tools.fraction_parts` | `scene`, choice of four fractions | A bar of four equal parts with one, two, three, or four parts filled. Beside it stands the fraction as a stacked fraction: the count of the filled parts over the count of all parts. | `numbers.fractions` |
| `math.tools.mixed_number` | `scene`, steps | Seven quarters as strips. The steps join four quarters into one whole strip, and the screen shows the stacked fraction seven over four and then one whole and three quarters. | `numbers.fraction-operations` |
| `math.tools.square_number` | `scene`, choice of 2, 3, 4, and 5 | A square of dots with the chosen count in each row and in each column. Under it stands the square of the number with its value, such as 3 with a raised 2 and 9. | `numbers.factors-primes` |
| `math.tools.pie_parts` | `scene`, choice of four parts | A circle cut into four sectors of different sizes, each a polygon in its own color, with a short label. The choice lights one sector and shows its share as a fraction of the whole. The four shares are quarters and eighths, so each fraction is simple. | `numbers.graphs-data`, `numbers.fractions` |
| `math.tools.points_line` | `scene`, steps | A grid with numbers on both axes. Each step puts one more point of the rule "one step to the right, two steps up". The last step joins the points with one line. | `numbers.grid-coordinates`, `numbers.number-patterns` |

## Notes

- Each number on a screen is right. Calculate it again before you write it.
- The sign between the numbers of a point and the decimal mark follow the language of the block, as in `content/plan/prompts/tools-3.md`.
- A stacked fraction comes from the element `formula`. If a label that follows the control draws as flat text, give each choice its own shape with `visible=`.
- A screen that the templates of today cannot make stays `planned`. Name it in the pull request, and say what is missing.
