# Android phone apps: calendar, reminders, alarms and calls

Bots on the paired computer can use the calendar, the reminders and the alarms
of this phone. The computer sends a job, the phone runs it, and the phone
answers.

## Rules

- Each app is off until the person turns it on in Settings, **Phone apps**.
- Calendar also needs the calendar permission. Reminders also need
  notifications.
- The phone checks the choice again for each job.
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
| `IncomingCallTest` | Ring, missed call, decline, one ring at a time, answer, unlock before the answer counts |
| `PhoneAppsTest` | Off by default, permission, registration, denied jobs |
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
9. Turn off Calendar. The next calendar request of a bot must fail.
