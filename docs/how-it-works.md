# How the app works

What each part of the Housework Scheduler does, grouped by area, with the API it uses. Setup, tests and deployment are in the [README](../README.md). BILLIAMVT-*n* numbers are the Jira stories that explain why something works the way it does.

- [The week](#the-week)
- [Tasks](#tasks)
- [Backlog](#backlog)
- [Household](#household)
- [Accounts](#accounts)
- [On a phone](#on-a-phone)
- [How the schedule is generated](#how-the-schedule-is-generated)
- [API](#api)

## The week

The home page shows the household's week, Sunday to Saturday, with today marked and overdue days labeled.

**Moving between weeks** (BILLIAMVT-58)
- Round **‹** and **›** buttons ("Previous week" and "Next week" to screen readers) sit either side of the title, up to 2 years ahead.
- The row under the title says "This week" on this week and **Back to this week** on any other, at the same height so the page doesn't shift.
- The title gives the year once, even across New Year ("Dec 27 – Jan 2, 2027"), so every week fits on one line, down to a 320 px iPhone SE.
- The arrows stay usable while a week loads, and only the latest week asked for is shown. The days dim only if a week takes more than 300 ms, so quick changes don't flicker; the list is `aria-busy` while loading.

**A day's actions.** Each day is a checklist row. Tap the circle to mark it done by you (tap again to undo). The **⋯** menu has:
- **Move**: a day picker in an action sheet (BILLIAMVT-56), from today up to 2 years ahead. The way to move a day without dragging (WCAG 2.2 SC 2.5.7).
- **Assign to me** and **Assign**: see [Assigning](#assigning).
- **Done by…** (BILLIAMVT-75), when the household has more than one member: an action sheet of the members (you first, and ticked) that marks the day done by everyone ticked: someone else, when one person checks off what another did, or several who did it together, each getting credit (BILLIAMVT-77). At least one must be ticked. The day shows "Done by Pat & Sam" ("Pat, Sam & Alex" for three), and the toast ("Vacuum done by Pat & Sam.") offers Undo. The circle still marks a day done by you alone. A day already done by someone else stays as it was, and the week reloads with a notice.
- **Mark in progress** / **Not in progress**: see [In progress](#in-progress).
- **Skip**.
- **Delete**, which asks first and removes only that day of a recurring task. For a one-off item it deletes the item and all its days; **Back to backlog** removes just the day.

**Dragging** (BILLIAMVT-28). A pending day can be dragged to another day of the shown week, from today on. On a phone, press and hold it for a fifth of a second (taps and scrolling work as usual, and the page doesn't scroll while a row is dragged); with a mouse, drag it. It uses the same API as Move. Drag-and-drop was built behind a feature flag, on in production from 2026-11-20; the flag mechanism was removed after the household week (BILLIAMVT-76, [decision 0002](decisions/0002-feature-flags.md) says how to restore it).

**Moving a day** (BILLIAMVT-27)
- Only a pending day moves. The task's rule doesn't change, and the day keeps its `originalDate`; moving it back there makes it a normal day again.
- Editing, pausing or resuming the task keeps the move, and deleting the task removes it.
- Done or skipped days, and a deleted task's days, can't be moved (409).
- After a move, a toast confirms it with **Undo**: 4 seconds, 6 with Undo, and it stays while touched. There's no Undo for an overdue day moved forward, since days can't move into the past.

**Move to today** (BILLIAMVT-62). When the shown week has overdue days (pending, before today, of a task that still exists; under Mine, only yours), a bar says "3 overdue" with **Move to today**:
- They all move to today in one request. A task gets at most one pending day today: if it already has one, its overdue days are skipped instead; otherwise its latest overdue day moves and older ones are skipped.
- The toast says what happened ("2 moved to today, 1 skipped (already on today).") and offers **Undo**, the only way a day can go back into the past.
- All the days are locked first. If any changed meanwhile, nothing moves (409) and the week reloads with a notice.
- A day moved this way counts on today in the usage query, not as missed on its old day.

**Everyone / Mine** (BILLIAMVT-66). A switch above the week, shown only when the household has more than one member.
- Mine shows days assigned to me (alone or with others) or to Anyone (still mine to pick up), days I started, days I did (alone or with others), and days I skipped. A day with only other members' tasks says "Nothing for you".
- The choice is remembered on that phone (`localStorage`, key `housework.weekFilter`); if storage is blocked it still works until a reload.

**Changes from other phones** ([decision 0007](decisions/0007-stale-screens-and-concurrent-changes.md))
- Coming back to the app reloads the week and backlog, so changes made on another phone show up.
- If you tap something that had already changed, the week reloads and a short notice says what happened, naming the member only when the app knows who did it, e.g. "Sam already marked Vacuum done."
- Changes lock the rows they touch, so two members changing the same thing at once don't overwrite each other.

**Confirmations and notices.** Confirmations (toasts) go away on their own; notices that explain something unexpected stay on the page.

### In progress

(BILLIAMVT-78) For longer jobs, so the household can see someone has started one.
- **Mark in progress** in a pending day's ⋯ menu, or a backlog item's, marks it started by you. The circle is half filled, and "In progress · Sam" shows under the name in place of the assignee. Tapping the circle still marks it done.
- A recurring task's day is started on its own, since the next time it's due hasn't started. A one-off item is started as a whole: it stays in progress in the backlog, once it's put on a day, and if it goes back to the backlog.
- Otherwise it's an ordinary pending day: it can be moved, assigned or moved to today, and still shows Overdue. Editing the task keeps a started day, as it keeps a moved one.
- Marking it done or skipped shows who did it instead; undoing that puts it back in progress.
- **Not in progress** stops it, whoever started it. The toast offers Undo, except after stopping someone else's start, since Undo can only start it as you.
- If someone else already started it, nothing changes and the notice says who ("Sam already started Vacuum."). Starting doesn't assign it; Mine shows days you started.
- Leaving the household or deleting your account stops what you'd started.

## Tasks

**Adding a task.** **Add a task** opens the New task form. Saving returns to the week with a toast, "Saved: Vacuum, every day.", that offers **Add another** (BILLIAMVT-57).

**Schedules** ([decision 0003](decisions/0003-recurrence-library.md)). A task repeats on a fixed menu; users never type rule text:
- every day
- every week on a day
- every 2–90 days
- every 2–52 weeks on a day
- every month on day 1–28 or the last day
- every 2–11 months, or every year (BILLIAMVT-60; every 3 months became every few months with 3, and existing tasks kept their schedule)
- **Never (one time)** (BILLIAMVT-59): pick a day, from today up to 2 years ahead, and the task goes straight onto it, without the backlog. It's a one-off item put on a day, so it behaves like a scheduled backlog item: deleting that day puts it back in the backlog. The form sends it as a backlog item with a `date`, which the backend checks like scheduling and saves in one transaction, so a refused day creates nothing.

The backend builds and checks the RFC 5545 rule (e.g. `FREQ=WEEKLY;BYDAY=SA`).

**Start date.** A task starts today in the household's time zone, unless its schedule lets you pick a start date: the first time it's due, from today up to a year ahead. The form previews it ("First time: Sunday, Nov 15"). An every-few-weeks task starts on the first chosen weekday on or after the date.

**Count from when it's done** (BILLIAMVT-63). A task that repeats every few days, weeks or months can tick this (off by default).
- Marking a day done, early or late, moves the next one to that many days, weeks or months after the day it's marked done (every few weeks: the first chosen weekday on or after that; every few months: that day of the month).
- The task's pending, unmoved later days are rebuilt from there, as an edit does. Skipping changes nothing.
- Undoing that Done (tapping it again, or changing it to skipped) puts the schedule back, using the anchor saved with it (`task.anchor_before_done`, `anchored_by`). Only the latest Done can be undone this way.
- Your tasks shows it as "Every 10 days after it's done", and the week reloads after such a Done since later days move.
- The task is locked before the day, as edits do, so two members marking days done at once end with one schedule; the second finds its day replaced and reloads.

**Colors** (BILLIAMVT-65). The form's **Color** picks one of 8 colors (red, orange, yellow, green, teal, blue, purple, pink) or None, for any task including a one-time one. What a color means is up to the household.
- It shows as a dot before the task's name on the week, the backlog and Your tasks, and screen readers hear its name ("Teal: Dishes"). The picker's swatches are named radios, and the chosen color is also written out under them.
- The API sends and stores the name (`"color": "TEAL"`) and refuses one it doesn't know (400). Each name maps to a shade in `styles.scss` (`--task-*`), at least 4:1 against the page and the today card in light and dark mode.

**Your tasks** lists the household's tasks, each with its assignee and when it was last done and by whom ("Last done Thu, Nov 12 by Sam", or "by Pat & Sam" when done together; skipped days don't count, and the week keeps each day's detail). Each task can be:
- **edited**: a changed schedule applies from today on; past, done and moved days are kept.
- **paused**: no new days. Resuming continues the task's own rule from today without filling in the pause.
- **deleted** after a confirmation: its past days stay on the week as history; upcoming ones are removed.

### Assigning

(BILLIAMVT-64; several people since BILLIAMVT-77)
- The task form's **Assigned to** gives the whole task to one or more household members, as checkboxes. None ticked, or **Anyone**, leaves it for Anyone (the default). **Assign to me** beside it ticks just you (BILLIAMVT-71).
- A pending day shows its assignees' first names in teal ("Pat & Sam"; read as "Assigned to Pat & Sam"). Anyone shows nothing, and done or skipped days show who actually did them instead.
- **Assign** in a day's ⋯ menu gives just that day its own assignees, or Anyone, in an action sheet of checkboxes: you first, as "Me (Pat Lee)", then Anyone, then the others. That day keeps its assignee when the task's assignee changes later, and editing or pausing the task keeps it, as with moved days; the other days follow the task.
- **Assign to me** (BILLIAMVT-71) in a pending day's ⋯ menu does the same in one tap: the day is assigned to just you, in place of anyone else, with the usual toast and Undo. It isn't shown when you're already the only assignee.
- The toast ("Vacuum on Saturday: Sam.") has **Undo**, which puts the day back exactly as it was: a day that followed the task follows it again (each day's `assignmentSet` says whether it has its own assignee), and a day with its own assignees gets them back.
- Only pending days of tasks that still exist can be assigned (409 otherwise), and only to members of the household (400).
- Someone who leaves the household or deletes their account is taken off its tasks and days; the others assigned stay, and with nobody left it's Anyone. Anyone can still mark any day done.

## Backlog

One-off jobs with no set day, under the week.
- The quick-add form takes a name (up to 100 characters) and optional minutes (1–1440). It stays one line, so an item is assigned after it's added.
- **Schedule** puts the item on a day, from today on. On the week its ⋯ menu has **Back to backlog**, which removes the day without asking, since it's easy to reverse.
- The ⋯ menu has:
  - **Mark done**: on a day up to today, with **Done by** checkboxes when the household has more than one member (Me ticked; BILLIAMVT-75, several since BILLIAMVT-77). For logging a one-off after the fact.
  - **Assign to me** and **Assign**: who it's for, as on the week, with Undo (BILLIAMVT-64, BILLIAMVT-71). Once it's put on a day, the day follows it.
  - **Mark in progress** / **Not in progress**: see [In progress](#in-progress).
  - **Delete**.

## Household

Everyone belongs to one household, which shares a schedule ([decision 0005](decisions/0005-household-data-access.md)).
- After signing up, the home page asks you to **create a household** (you choose its name) or **join one** with an invite code. A new household uses the browser's time zone to decide what "today" is.
- **Settings → Household** shows its members and its invite code. Any member can rename it.
- **Inviting someone** (BILLIAMVT-70). **Share** opens the browser's share sheet where there is one (the Web Share API, as on iPhone: a short message, the code and a link to the app, e.g. to text it). **Copy** shows a toast, "Invite code copied.", with the button reading Copied for a few seconds. Browsers only allow copying on secure (https) pages and can refuse it; then the app says so and selects the code to copy by hand (the phone test server is plain http, so it shows that message there).
- **New code** replaces the code, and the old one stops working.
- **Join another household** moves you to a different one. If you were the only member of your old household, it's deleted (the app warns first).
- The API never takes a household ID: every endpoint uses the logged-in user's household, and another household's records return 404.

## Accounts

Login uses JWTs ([decision 0004](decisions/0004-authentication.md)).
- **Create an account** registers and logs you in. Register and login return a token valid for 30 days; the front end keeps it in the browser's `localStorage` and sends it as `Authorization: Bearer <token>`.
- Every other `/api/**` endpoint needs the token. `/actuator/health` stays public.
- Logging out discards the token in the browser. A token stops working if its account is deleted.
- **Edit name** (BILLIAMVT-68), under Settings → Account: the name the household sees, with registration's rules (required, up to 100 characters).
- **Change password**: the current password, then a new one of 8 to 72 characters; 403 if the current one is wrong, and nothing changes. Errors show on their field. This phone stays signed in, and so does any other phone until its token expires, since tokens aren't tied to the password. Changing the email isn't offered, since it's the sign-in identity.
- **Delete account** permanently deletes the account after asking for the password. The household keeps tasks the user completed, without their name; if they were its only member, the household and its tasks are deleted too.
- **Settings** and **Your tasks** each have a **Back to the week** link at the top, since the home-screen app has no Back button (BILLIAMVT-69).

## On a phone

(BILLIAMVT-53)
- **Install it.** In Safari on the live site, **Share → Add to Home Screen** installs the app with its icon. It opens full screen without Safari's bars, and content stays clear of the notch and home indicator (`viewport-fit=cover` with `env(safe-area-inset-*)`). On Android, Chrome offers **Install app**.
- **No service worker**, so the app doesn't work offline and always loads the latest deploy (revisit if feedback asks for offline).
- **No reload button**, so when the week, backlog, task list or household fails to load, a **Try again** button appears under the error. When the app comes back into view, it checks whether a newer version is deployed (by comparing the hashed `main-*.js` in `index.html`) and reloads to it, unless an action sheet is open or a form has unsaved changes (`frontend/src/app/shared/app-update.ts`).
- The manifest is `frontend/public/manifest.webmanifest`, with relative paths so it works under GitHub Pages' `/SDEV-590-Project/`. The icons in `frontend/public/icons/` are exported from `icon.svg`, a house with a tick drawn inside the maskable safe zone, so one drawing serves every size; re-export the PNGs if it changes. Chrome DevTools **Application → Manifest** shows any install problems.

## How the schedule is generated

- A task is stored as a rule; its days are **occurrences**, one per date, stored separately, so moving or completing a day doesn't change the rule.
- Occurrences are generated on demand, with no nightly job, since the free Render instance sleeps. Creating a task generates its next 4 weeks (`app.schedule.weeks-ahead`), and loading a week generates whatever its range still needs.
- Each task records how far it's been generated (`task.generated_through`), so days nobody viewed are still filled in and show as overdue (pending, before the household's today).
- A schedule request covers at most 6 weeks and at most 2 years ahead.
- Dates come from `RecurrenceCalculator` (ical4j behind an interface, [decision 0003](decisions/0003-recurrence-library.md)).
- Done by and Your tasks' "Last done … by" name everyone who did it, as ticked with Done by. The usage query counts days, so a day done together counts once.

## API

Every endpoint except register, login and `/actuator/health` needs the token. Dates are `YYYY-MM-DD`.

| Endpoint | What it does |
|---|---|
| **Accounts** | |
| `POST /api/auth/register` | Create an account; returns a token |
| `POST /api/auth/login` | Log in; returns a token |
| `GET /api/me` | The logged-in account |
| `PUT /api/me` | Change my name: `{"displayName": "…"}` |
| `PUT /api/me/password` | Change my password: `currentPassword`, `newPassword` |
| `DELETE /api/me` | Delete my account: `{"password": "…"}` |
| **Household** | |
| `GET /api/household` | My household, its members and invite code |
| `POST /api/household` | Create one: `name`, `timeZone` |
| `PATCH /api/household` | Rename it |
| `POST /api/household/join` | Join one: `{"inviteCode": "…"}` |
| `POST /api/household/invite-code` | Replace the invite code |
| **Tasks** | |
| `GET /api/tasks` | The household's tasks |
| `POST /api/tasks` | Create one: schedule choices, plus optional `assigneeIds`, `color`, `afterDone` |
| `GET /api/tasks/{id}` | One task |
| `PUT /api/tasks/{id}` | Edit it |
| `POST /api/tasks/{id}/pause`, `/resume` | Pause or resume it |
| `DELETE /api/tasks/{id}` | Delete it |
| **The week** | |
| `GET /api/schedule?from=…&to=…` | Generates what the range needs and returns its days, with task names, an `overdue` flag and who started each (`startedById`, `startedByName`) |
| `PUT /api/occurrences/{id}/status` | Done, skipped or pending: `{"status": "DONE"}`, optional `doneByIds` (household members, at least one; 400 otherwise). Left out, it's the caller |
| `PUT /api/occurrences/{id}/date` | Move a day: `{"date": "…"}` |
| `PUT /api/occurrences/{id}/assignee` | Assign a day: `{"assigneeIds": [1, 2]}`, or `[]` for Anyone |
| `DELETE /api/occurrences/{id}/assignee` | The day follows its task's assignee again |
| `PUT /api/occurrences/{id}/progress` | Mark a day in progress by me (409 if someone else started it) |
| `DELETE /api/occurrences/{id}/progress` | Not in progress any more |
| `DELETE /api/occurrences/{id}` | Delete a day (a backlog item's day goes back to the backlog) |
| `POST /api/occurrences/roll-forward` | Move to today: `{"ids": [...]}` |
| `POST /api/occurrences/roll-forward/undo` | Undo it: `moved` (id and old date) and `skipped` ids |
| **Backlog** | |
| `GET /api/backlog` | The backlog, with `assigneeIds`, `color` and `startedById` |
| `POST /api/backlog` | Add an item: `name`, optional `estimatedMinutes`, `color`, `assigneeIds`, and `date` to put it straight on a day |
| `PUT /api/backlog/{id}/schedule` | Put it on a day: `{"date": "…"}` |
| `POST /api/backlog/{id}/done` | Mark it done on a day: `date`, optional `doneByIds` |
| `PUT /api/backlog/{id}/assignee` | Who it's for: `{"assigneeIds": [2]}`, or `[]` for Anyone |
| `PUT /api/backlog/{id}/progress` | Mark it in progress by me (409 if someone else started it) |
| `DELETE /api/backlog/{id}/progress` | Not in progress any more |
| `DELETE /api/backlog/{id}` | Delete it and all its days |

**Where it's stored.** Assignees: `task_assignee`, `occurrence_assignee` and `occurrence.assignment_set` (V5, V9). Who did a done day: `occurrence_done_by` (V9); `occurrence.completed_by` is who marked it done or skipped. The single `assigned_to` columns from V5 were dropped in V10 (BILLIAMVT-79). Colors: `task.color` (V6). Count from when it's done: `task.repeat_after_done`, `anchor_before_done`, `anchored_by` (V7). In progress: `occurrence.started_by`/`started_at` for a recurring task's day, `task.started_by`/`started_at` for a one-off item (V8).
