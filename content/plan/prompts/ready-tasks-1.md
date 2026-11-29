Write ten ready task screens of the Alphy content base: tasks that the screen checks, made with the task templates of today. The result is one pull request to `main` of this repository.

Follow `content/plan/prompts/ready-screens-1.md` in each point: the context, what to read first, the entry and the file, the build, the checks, the limits, and the form of the pull request. This file gives only the changes.

## The changes

- The branch is `content/ready-tasks-1`.
- The pull request has the title "Add ten ready task screens".
- Read `kit/README.md` for the task templates `collect` and `predict` too: the lines of each, the check by the host, and the run of a prediction. Two fixtures are the models: `kit/test/fixtures/template/collect-stones.plan` and `predict-cart.plan`.
- The screens are the 10 records of `content/plan/depth/ready-screens.json` with `"now": true`: 5 with the template `collect` and 5 with `predict`. Take the topic, the line, and the pictures of each from that file. Read the activities of the topic in `content/plan/depth/activities.json` for the context.
- Choose the id of each screen by the guide: the folder of its first picture, or `math/tasks` for a task with no picture, and a name of what the child does.
- `ages`: the band of the record, from 3 or from 5, to at most 10.

## What makes a good ready task

- The task has one clear right answer, and the screen checks it.
- The say line asks the question in one short sentence of at most 90 characters. A child of 3 to 5 cannot read: the voice asks, and the pieces are pictures or dots.
- A count stays inside the range of its topic: to 10 for ages 3 to 5, to 20 for ages 5 to 7.
- Each fact of a prediction is right. Check it before you write it: which cup melts the ice first, which shirt gets warmer in the sun, which thing lets the light through.
- The run of a prediction shows the answer clearly. A run that changes only the text is not a run.
- The lines for a right and for a wrong answer are kind. No line blames the child.
- The record of `world.heating-cooling` is the task version of the ready screen `world.food.melt_or_freeze`. Write it as a new entry beside that screen. Change no other screen.

## The look check

On an emulator: each screen at the phone size and the fold size, in Russian and in English, in the light and the dark theme, at the start. In Russian at the phone size also after a wrong answer and after the right answer. Look at each capture. On the emulator `StageReadyScreenTest` must pass.

A screen whose pictures are not on `main`, or that its template cannot make, stays `planned`. Name it in the pull request with its reason.
