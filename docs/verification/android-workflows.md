# Android Workflows

The Automations tab lists the workflows of the computer under the routines. A
workflow opens its steps and its runs, and a run opens what each step did. The
app reads `GET /api/workflows`, `GET /api/workflows/:id`,
`GET /api/workflows/:id/runs` and `GET /api/workflow-runs/:runId`. A failed step
starts again with `POST /api/workflow-runs/:runId/steps/:stepId/run-again`. The
phone does not edit workflows. The tests use made-up data and a loopback server.
Do not pair a verification build with a live desktop.

## Tests

From `android/`:

```sh
./gradlew :core:test --tests '*WorkflowsTest*'
./gradlew :app:testDebugUnitTest --tests '*AutomationsWorkflowsTest*' --tests '*NavigationTest*'
```

`WorkflowsTest` reads the server fixtures `workflow*.json`: a list, an empty
list, one workflow, its runs, a failed run, the completed run that followed it,
and both answers to a run again. `AutomationsWorkflowsTest` drives the real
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
9. Older computer without workflows: the Automations tab has no **Workflows**.
