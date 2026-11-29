Write 24 ready screens with a control for the numbers topics of ages 8 to 10. The result is two pull requests to `main` of this repository, 12 screens in each.

Follow `content/plan/prompts/tools-1.md` in each point: the context, what to read first, what makes a good screen, the steps, the limits, and the form of the pull request. This file gives only the changes.

## The changes

- The branches are `content/tools-3a` and `content/tools-3b`. The first pull request holds the first 12 screens in the order of the file, and the second holds the other 12.
- The screens are the 24 records under `ready_screens` in `content/plan/fill-8-10/plan.json` whose id starts with `math.tools.`. Each record gives the id, the template, one line of what the control changes, and the tool. Read the record of the tool in `content/plan/fill-8-10/tools.json`, and the activities of the topic in `plan.json`.
- `topics`: the topic of the record, with `_` in place of `-`. `ages`: from the first age of the topic in `content/plan/topics.json` to 10.
- The records are a plan. No one compiled them. A screen that the templates of today cannot make stays `planned`: name it in the pull request, and say what is missing.
- The pull requests have the titles "Add ready screens for the numbers of ages 8 to 10, part 1" and "part 2".

## What is right for this band

- Each number on a screen is right. Calculate it again before you write it: 478 + 356 = 834, 23 x 14 = 322, the mean of 2, 5, 3, 6, and 4 is 4.
- A screen shows the way, not only the result: each step of a written sum writes one digit, and each part of an area model has its product.
- The decimal mark, the sign of multiplication, and the way to write a point follow the language of the block: «0,35» and «(3; 4)» in Russian, "0.35" and "(3, 4)" in English.
- A screen with money uses a price with no currency name, or the word of the block language for a coin of no country.
- The say line of a step is one short sentence of at most 90 characters. It says what changed in this step.
- A screen stays inside the budget of one reply and inside the cap of the shapes. If a screen passes one, make it simpler: fewer steps, or smaller numbers.
