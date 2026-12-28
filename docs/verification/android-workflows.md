# Android Workflows

The Automations tab lists the workflows of the computer under the routines. A
workflow opens its steps and its runs, and a run opens what each step did. The
app reads `GET /api/workflows`, `GET /api/workflows/:id`,
`GET /api/workflows/:id/runs` and `GET /api/workflow-runs/:runId`. A failed step
starts again with `POST /api/workflow-runs/:runId/steps/:stepId/run-again`. The
phone changes only the instruction of a bot step, the question of an AI check and the
text of a **Post results** step, with `PATCH /api/workflows/:id/words`. The computer has
this route from the release after v0.1.246. The tests use made-up data and a loopback server.
Do not pair a verification build with a live desktop.

## Tests

From `android/`:

```sh
./gradlew :core:test --tests '*WorkflowsTest*'
./gradlew :app:testDebugUnitTest --tests '*AutomationsWorkflowsTest*' --tests '*NavigationTest*'
```

`WorkflowsTest` reads the server fixtures `workflow*.json`: a list, an empty
list, one workflow, its runs, a failed run, the completed run that followed it,
both answers to a run again, and the answers to a change of a step's words. `AutomationsWorkflowsTest` drives the real
Automations tab and both screens. It also writes them, light and dark, to
`app/build/design-screens/`.

## By hand

1. Computer with workflows: **Workflows** shows under the routines, and each row
   names the routines that use it.
2. Open a workflow: the steps show in the order they run, with the bot and its
   task. Its runs show below, newest first.
3. Tap **Run now** next to a routine: a new run shows in the list and its status
   changes within a few seconds.
4. Open a run that failed: the failed step shows the error and **Run again from
   here**. The steps before it show their output and have no such button.
5. Tap **Run again from here**: a text says that a new run started. Go back: the
   new run is at the top.
6. Tap the chat button of a step: the exact thread opens. Back returns to the run.
7. Delete the run or the workflow on the computer and pull down: the page says
   that it is gone.
8. Stop Seira on the computer and pull down: the last page stays or a text with
   **Try again** shows. Start it again: the page loads.
9. Block `/api/routines` with a workflow open and pull down: its routines and **Run
   now** stay. Open another workflow: a text says that the routines did not load, with
   **Try again**. It does not say that no routine runs the workflow.
10. Older computer without workflows: the Automations tab has no **Workflows**.
11. Tap **Edit** at a bot step, change its instruction and tap **Save**: the row shows
    the new text, and so does the workflow on the computer. A wait, a rule, a note and
    an event step have no **Edit**.
12. Tap **Edit**, type a text, change the same step on the computer, then tap **Save**
    on the phone: a text says that the workflow changed, the row shows the text of the
    computer, and your text stays. Tap **Save** again: your text is saved.
13. Type a text and go back: the app asks before it drops the text. Type a text and open
    a run, then go back: the text is still there. Do the same with a chat from a
    notification, then open the workflow again.
14. Turn the phone with an unsaved text: the text stays.
15. Open the keyboard on a step at the bottom of the page: the field stays in view.
16. Computer with v0.1.246 or older: no step has **Edit**.

## The dot of the Automations tab

The tab shows a red dot while an automation of the list has a failed or missed run
that nobody has looked at. The app reads `GET /api/routines?since=` and marks a run
with `POST /api/routine-runs/:id/seen`. `AutomationProblemsTest` checks the rule and
the calls.

1. On the computer, let a run of an automation fail and do not open it there. The
   dot shows within a few seconds. TalkBack reads "Automations, an automation needs
   attention". The Inbox number counts the failed run.
2. Open Automations: the dot goes away on the phone and on the computer. The Inbox
   number stays, as it does on the computer. **Move to Done** on the Board takes the
   run out of it.
3. Block `/api/routine-runs` and repeat step 1. Open Automations: the dot stays.
   Unblock the route and open Automations again: the dot goes away.
