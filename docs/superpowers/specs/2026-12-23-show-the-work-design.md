# Show the work: design

Approved by the user on 2026-12-23. The drawn screens are [light](assets/show-work/light.png) and [dark](assets/show-work/dark.png). The goals in them are examples.

## Intent

Alphy works on goals while the app is closed. Today the person sees a finished result and little else. In two live runs, a mini-app took 95 s and 289 s, and Android can stop the job. The person must see what Alphy does now, stop it, and repeat a failed run.

## Decided with the user

1. **One list in «Мои проекты».** The section «Работа Alphy» replaces the list of ready results. It shows the work in progress, the questions that wait for an answer, the ready results, and the failed runs.
2. **Real steps.** The page of a goal shows four steps: records chosen, form chosen, building, check and save. The bar counts steps. No percentage and no time estimate is shown.
3. **Stop.** It ends this run, and the goal stays. Alphy does not start it again by itself. A request that was already sent can still cost money.
4. **Retry.** The page says what failed. It also says that a retry makes new paid requests.
5. **Notification.** It is silent while work runs. It has the step and «Остановить», and it never has the text of the goal.

The scope is the work on goals from the talk. Automations and mini-apps that the person starts in the chat are not in this version.

## Approaches

| Approach | Trade-off |
| --- | --- |
| **A list in «Мои проекты» with a notification (chosen)** | One place, where the ready results are already. The person must open the tab or see the notification. |
| A separate tab | Always visible, but it adds a fourth place to look. |
| Only a notification | The least work, but it disappears, and a failed run stays invisible. |

## Calls of the builder

- The step of a run lives in the memory of the process. When the process ends, the ledger already repairs the run, so a saved step would be wrong.
- A result with no mini-app goes from step 2 to step 4, because its screen comes in the same answer.
- The ledger saves the kind of the last failure and its step, so the page can name them after a restart. For a failure from an older version, the page shows the present general text.
- Order of the list: in progress, needs an answer, new results, failed or stopped, then results that the person already opened. The first four groups are always complete. The last group shows three, then «Ещё».
- A goal that waits for the network or for the daily limit is in the first group, with its reason. Otherwise the person sees no sign of it.
- After a stop, a changed fact and the day before the date do not start the goal. Only «Повторить» or new words of the person about the goal do. Reminders at a named time still come.
- The notification follows the switch for notices in Alphy and the permission of Android. It is hidden on the lock screen, as the present notices are.
- «Пауза» stays a different action: it stops all future work on the goal.

## Not a goal

- No new paid request, and no change to the limits (10 for a run, 20 for a day).
- No history of all runs. The page of the goal has it under «Что отправлено».
- No display of money. The app does not know the price.

## This is a failure even if it works

- A step that the app shows did not happen.
- The list says that work runs when no job runs.
- A stop leaves a request running, or the goal starts again by itself.
- A result that was saved in the same moment disappears because of a stop.
