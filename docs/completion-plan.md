# Course app completion

## Accepted product requirements

- Current/next-course notification persists outside the activity; separate configurable advance reminders. Show the live card from one hour before the first lesson through the last lesson on teaching days. Keep notification wording short. Preserve configured reminder time; default new installs to ten minutes.
- Seven-day timetable by default, adjustable in settings. Full readable course names and rooms; vertical scrolling is acceptable. Reduce header and card whitespace. Keep advanced options out of basic settings.
- Paper, pastel, and night themes; custom image, crop/position, contrast, card opacity, course colors, and text size. Apply the visual system across screens.
- Stable official authentication and session reuse. External official authentication is permitted. Every visible action must provide useful feedback; no inert authentication buttons.
- Excel grid timetable import: weekday columns, period rows, merged multi-period cells, multiline lesson details. Preserve tabular XLSX/CSV and ICS import. Missing week applicability requires a deliberate selection before import.
- Exams: official sync plus local additions/edits. Empty rooms: real portal data, scoped query first, optional current-campus weekly cache, incremental progress and cancellation. Missing data is unknown, not free.
- Shared availability: internet-accessible invitation groups, free/busy only, persistent device identity, owner invite rotation/member removal/group dissolution, and member leave. Use existing Azure resources after identifying a safe deployment target.
- Finish and verify existing group, exam, classroom, widget, export, editing, and settings flows. Standardize behavior, fully test the owner's vivo first, then run an explicit compatibility matrix.
- Frontend design receives an independent agy critique using the specified JMS desktop launcher; raw credentials, phone databases, and personal diagnostics are excluded from review context.
- UI and notification text contains only useful labels and state. Diagnostic fields belong in details.

## Integration checkpoints

1. Preserve dirty source snapshot; inventory actual feature gaps and official API contracts.
2. Integrate Excel parser and notification fixes with regression evidence.
3. Integrate themes, readable timetable, simple settings, and authentication/exam/classroom flows.
4. Integrate invitation service and Android client; verify group permissions, persistence, and two independent clients.
5. Validate imports/exports/widgets/reminders and real phone operation; build and upgrade without losing local data.
6. Deploy the small group service to the selected existing Azure target, verify public HTTPS and cross-network behavior, and record remaining device coverage honestly.

## Working arrangement

The primary agent is the only writer to the main checkout. Notification and Excel workers use source-snapshot staging directories; the group-service worker owns a separate new directory. Integrate serially after comparing original hashes. No commit, push, or unrelated infrastructure changes are implied. Only one Android/Gradle build runs at a time.

## Design direction

The timetable is the main surface. Use a compact week/day rail, full multiline course and room text, and period heights based on content rather than empty fixed-height boxes. Keep diagnostics, marketing language, emoji status labels, and unrelated metadata out of the main flow.

- Paper: cool paper `#F4F7FB`, ink `#1E3150`, blue `#4D6CFA`, soft boundary `#DCE4EF`.
- Pastel: pale rose `#FFF9FD`, plum `#674A82`, mint `#CDEEE9`, lavender `#E4D9FC`.
- Night: navy `#111B2C`, light ink `#E3EDF8`, cyan `#80BFCF`, slate `#26384D`.
- Use the device's legible CJK sans-serif for content; stronger weight for course titles and restrained monospaced digits for times. Preserve font scaling and avoid new font dependencies.

## Evidence boundary

Tests/builds, actual device outcomes, official-service contracts, and public deployment are separate checks. A visible menu or local mock response does not establish feature completion.

As of 2026-09-10, debug and instrumentation APKs build successfully and 152 JVM tests pass. Eleven authentication/extraction JavaScript checks and 23 backend/storage tests also passed. The vivo upgrade retained the existing 45 courses and official WebView session; Excel file selection and the four-course merged-grid preview were exercised without replacing the user's timetable.

The invitation service is deployed as `ca-npucourse-groups` in the existing Azure Container Apps environment, using a dedicated Azure Table and managed identity. Public HTTPS authorization, invitation revocation, revision conflicts, and persistence through an actual revision restart passed using disposable synthetic groups. A Windows client created a separate test group, an Azure VM independently joined and uploaded busy intervals, and Windows observed the update; the disposable group was then dissolved. See the backend deployment documentation for scope and operational limits.

After reconnection on 2026-09-10, the old notification fixture was removed with exact-identity checks and all 45 original courses were verified unchanged. The compact timetable and latest package were installed on the vivo; seven-day layout and dark-theme switching were observed, then the paper theme was restored. Phone group creation, busy upload, membership recovery after app process restart, and dissolution passed.

Notification instrumentation passed foreground posting, HOME survival and activity-finish checks and verified cleanup. The OEM froze the test process after activity finish; the system notification list still contained the app's live notification before an external app launch resumed the runner for final checks/cleanup. This is not uninterrupted execution or reboot/Doze/force-stop acceptance.

Native HTTP classroom requests returned 412; the replacement uses bounded same-origin requests within the official WebView session. It builds and passes the nine classroom regression tests, but live classroom/exam acceptance awaits reauthentication: the official exam page now displays the school login screen, and the user chose to log in later. Custom image/color interactions, launcher widgets, sharing, and wider device compatibility remain pending.
