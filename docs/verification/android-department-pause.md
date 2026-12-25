# Pause a department on Android

The menu of a department on the chat list pauses and resumes it. The tests in
`DepartmentPauseTest`, `PauseClientTest`, `SessionRuntimeIsolationTest` and
`DepartmentPauseRowTest` cover the states below with a fake computer.

Check on a phone against a real computer:

1. As an admin, open the menu of a department. "Pause department" shows after
   the state has loaded. As a member, or with a computer that does not have the
   route, the row does not show.
2. Give a bot of the department work, then tap "Pause department". The app asks
   first. Cancel sends nothing.
3. Confirm. The row is off until the answer comes, then it says "Resume
   department", and the work of the bot has stopped on the computer.
4. Pause one bot of the department by itself, then resume the department. The
   menu says how many bots are still paused on their own.
5. Pause every bot, then resume the department. The menu says that every bot is
   still paused.
6. Turn on flight mode after the menu has opened, then confirm a pause. The app
   says that it could not pause or could not check, and sends nothing again by
   itself.
7. With TalkBack on, the result is read out when it appears.
