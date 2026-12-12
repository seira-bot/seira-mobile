# Android phone apps: calendar, reminders and alarms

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
- An alarm that is more than 10 minutes late shows a notification and does not
  ring.
- The lock screen does not show the title of a reminder.

## Covered by unit tests

| Class | What it proves |
|-------|----------------|
| `PhoneJobClientTest` | Methods, paths and bodies of the phone protocol |
| `PhoneJobRunnerTest` | Register, lease, answer, retry, refuse, backoff |
| `PhoneTimeTest`, `ReminderRulesTest` | Times, all-day days, free time, reminder rules |
| `PhoneCalendarTest` | The calendar tools on a SQLite copy of the calendar provider |
| `PhoneRemindersTest`, `ReminderCenterTest` | The reminder tools, the system alarm, the notifications and their buttons |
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
6. Turn off Calendar. The next calendar request of a bot must fail.
