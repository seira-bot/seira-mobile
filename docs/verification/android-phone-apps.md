# Android phone apps: calendar, reminders, alarms and calls

Bots on the paired computer can use the calendar, the reminders and the alarms
of this phone. The computer sends a job, the phone runs it, and the phone
answers.

## Rules

- Each app is off until the person turns it on in Settings, **Phone apps**.
- The choice is for one paired computer. Another computer starts with each app
  off. When the person removes a computer, its choices go too.
- Calendar also needs the calendar permission. Reminders also need
  notifications.
- A switch in Settings shows the choice of the person, also while Android blocks
  the app. Then a second row opens the Android permission, and the switch can
  still turn the app off.
- The phone checks the choice of that computer again for each job.
- A reminder belongs to the computer whose bot set it. Bots of another computer
  cannot see or change it. When the person removes a computer, its reminders go
  and the others stay.
- When a bot or the person completes, deletes or moves a reminder, its alert
  stops.
- A bot can change or delete one occurrence of a repeating event. The phone
  checks first that the series has this occurrence. It refuses to move or delete
  the series.
- An event and its guests are saved together, or not at all.
- The computer decides which bot may read or change an app.
- The phone takes jobs only while Seira is connected.
- A reminder that is saved alerts without a connection, also after a restart.
- A reminder in the list "Alarms" rings like an alarm clock. All others show a
  notification.
- A reminder in the list "Calls" rings like an incoming call for 45 seconds.
  Then it becomes a missed call, which the person can snooze.
- Answer opens the chat with the chief of staff and starts a Live call there.
  The first call on a phone shows the Live call disclosure first.
- A call does not ring during a Live call, during another ring, or when it is
  more than 10 minutes late. It becomes a missed call.
- An answer is for the call that rang. When a bot cancels or moves the call
  before the phone is unlocked, no Live call starts.
- A call belongs to the computer whose bot set it. When the phone uses another
  computer, the ring screen shows the name of the computer that calls. After
  Answer the app asks before it switches. When the person switches computers
  before the Live call starts, no call starts.
- Only the ring screen of this app can answer. The ring screen is not exported,
  and the answer stays in process memory.
- An alarm that is more than 10 minutes late shows a notification and does not
  ring.
- The lock screen does not show the title of a reminder. The ring screen does
  not show the reason for the call on a locked phone.

## Covered by unit tests

| Class | What it proves |
|-------|----------------|
| `PhoneJobClientTest` | Methods, paths and bodies of the phone protocol |
| `PhoneJobRunnerTest` | Register, lease, answer, retry, refuse, backoff |
| `PhoneTimeTest`, `ReminderRulesTest` | Times, all-day days, free time, reminder rules |
| `PhoneCalendarTest` | The calendar tools on a SQLite copy of the calendar provider |
| `PhoneRemindersTest`, `ReminderCenterTest` | The reminder tools, the system alarm, the notifications and their buttons |
| `AnsweredCallTest` | The computer of the call: switch before Answer, during the connection wait and before the chat opens |
| `LiveCallChatWiringTest`, `LiveCallManagerTest`, `SessionLiveCallTest` | The computer of the call after the chat takes it: switch at the first-call notice, at the microphone sheet, while the offer is built and before the start request |
| `IncomingCallTest` | Ring, missed call, decline, one ring at a time, answer, unlock before the answer counts, cancel, move or switch of computers during the unlock |
| `PhoneAppsTest` | Off by default, permission, registration, denied jobs, two computers, a job that stops an alarm |
| `PhoneAppsSectionTest` | The switches and the permission rows in Settings |
| `PhoneAppsManifestTest` | Permissions, receiver not exported, restart permission in release |

## Needs a real device

Robolectric does not have the calendar provider of Android, and it does not
ring. Check these on a phone with a Google account:

1. Turn on Calendar. Ask a bot for the events of this week. Compare them with
   the calendar app.
2. Ask a bot to create an event, to move one occurrence of a repeating event,
   and to delete that occurrence.
3. Ask a bot to set an alarm two minutes ahead. Lock the phone. The alarm must
   ring on time and repeat until you tap Done or Snooze.
4. Set an alarm, restart the phone, and do not open Seira. The alarm must ring.
5. Turn off the exact alarm access. Settings must show **Allow exact alarms**.
6. Ask a bot: "Call me in two minutes". Lock the phone. The ring screen must
   show over the lock screen, with the ringtone of the phone. Tap Answer and
   unlock. The Live call must start in the chat with the chief of staff.
7. Do step 6 again without an answer. After 45 seconds the phone must show a
   missed call.
8. On Android 14 or later, turn off full-screen notifications for Seira.
   Settings must show **Allow full-screen calls**.
9. Ask a bot to add a guest to an event. Compare the event with the calendar app.
10. Turn off the calendar permission in Android. Settings must show the switch on
    and **Allow calendar access**. Turn the switch off. Allow the permission
    again. The switch must stay off.
11. Turn off Calendar. The next calendar request of a bot must fail.
12. Pair a second computer. Turn on Calendar for the first one. Switch to the
    second one. Settings must show Calendar off, and its bots must not read the
    calendar.
13. Ask a bot to delete a repeating event. The phone must refuse the series and
    delete one occurrence that you name.
14. Let a bot of the first computer set a call. Switch to the second computer.
    The ring screen must show the name of the first computer. Tap Answer. The app
    must ask before it switches. Cancel must start no call.
