# Contributing to Feyrel Calendar

Issues and pull requests are welcome in English or Russian. Use the [bug report](https://github.com/feyrel/calendar/issues/new?template=bug-report.yml) or [feature request](https://github.com/feyrel/calendar/issues/new?template=feature-request.yml) form. For a security concern, use [private reporting](SECURITY.md).

## Reproduce the problem

Include the app version, device and Android version. For date or reminder issues, include your time zone, locale and 12/24-hour preference. For Quick Add, give a fictional input, the date you tried it and the preview you expected. Redact personal events, credentials, calendars and server addresses.

## Send a change

1. Fork the project and create a branch from `main`. For larger changes, discuss the idea in an issue first.
2. Follow the [architecture guide](docs/ARCHITECTURE.md) to find the relevant module. Keep changes focused and add a regression test for a bug fix.
3. Keep user-facing text in resources. Update both English and Russian strings and check that the layout still works on a small screen.
4. Follow [building and testing](docs/BUILDING.md). Run the affected tests and state which checks you ran. Include screenshots with sample data for visual changes.
5. Explain the behavior before and after the change in your pull request. Call out any effect on saved calendars, backup compatibility or sync.

Keep generated files, signing material and local configuration out of commits. Contributions are distributed under [GPL-3.0-or-later](LICENSE).
