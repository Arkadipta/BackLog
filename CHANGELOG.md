# Changelog

Both apps share one version number.

## Unreleased

- **Android:** full-screen reminders, for the lists and tasks you choose (a list's More menu, or a task's reminder). While the phone is locked or asleep, their reminders open over the lock screen with its sub-tasks, Complete, Snooze and Dismiss.

## 0.1.0

The first release.

- **Tasks:** lists with colours and icons, sub-tasks, markdown notes, priorities, contexts (`@home`), your own fields (`ref:AC-12`) and statuses.
- **Quick add:** one line of text sets the list, date, time, priority, repeat, reminder, contexts, fields and notes.
- **Views:** Today, Planned and a calendar, with your device's calendar events shown beside your tasks. Filters, sorting and search.
- **Reminders and repeating tasks**, with Complete and Snooze on the notification.
- **Mac:** a global quick-add hotkey, a menu bar window, a command palette and full keyboard control. Needs macOS 26 and Apple silicon.
- **Android:** widgets for a list, the Today and Planned counts, and quick add; a quick-settings tile; and sharing text into BackLog. Needs Android 12.
- **Sync:** end-to-end encrypted, through your own Cloudflare Worker or a Syncthing folder. Optional.
- **Export and import** of everything as JSON, and a list setting that deletes completed tasks after a while.
