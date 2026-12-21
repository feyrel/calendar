<p align="center">
  <img src="docs/readme/calendar.png" width="100%" alt="Feyrel Calendar. Fast. Free. Built for productivity. December in month view with Saturday the 19th selected." />
</p>

<p align="center">
  <a href="https://github.com/feyrel/calendar/releases/latest"><img src="docs/readme/download.svg" height="42" alt="Download APK" /></a>
  <a href="https://github.com/feyrel/calendar/issues/new?template=feature-request.yml"><img src="docs/readme/suggest.svg" height="42" alt="Suggest a feature" /></a>
  <a href="https://github.com/feyrel/calendar/issues/new?template=bug-report.yml"><img src="docs/readme/report.svg" height="42" alt="Report an issue" /></a>
  <a href="#support-development"><img src="docs/readme/donate.svg" height="42" alt="Donate" /></a>
</p>

## Why yet another calendar?

- **Built for productivity.** Create events in one line of natural language. Quick Add can fill in ten details you’d otherwise enter by hand.
- **Bottom-first design.** Switch views, add an event or open settings from the bottom of the screen, within easy reach of your thumb.
- **Fast and lightweight.** The whole app is about 2 MB and opens quickly, even from a cold start.
- **Completely free.** End-to-end encrypted sync is included. No subscriptions or hidden paywalls.
- **Private and offline by default.** Your events stay on your device unless you choose to sync or export them. No account required. No ads, telemetry or analytics.

## Try Quick Add

Tap **+** and type your gym schedule. The preview updates as you type. Replace `#Fitness` with the name of one of your calendars, or leave it out to use your default calendar.

`Gym every mon, wed, fri at 18 for 2h @Club #Fitness !1d // leg days`

<p align="center">
  <img src="docs/readme/weekly.png" width="100%" alt="Quick Add previews a weekly Gym series on Monday, Wednesday and Friday, each from 18:00 to 20:00 at Club in the Fitness calendar with a reminder a day before, and a note reading leg days." />
</p>

You get a weekly series called Gym on Monday, Wednesday and Friday. Each workout starts at 18:00 and lasts two hours. With the example above, the location is Club, the calendar is Fitness, the note is “leg days” and the reminder is a day before.

Tap **Save** to add the series. Prefer a traditional event editor? Tap **Form** to adjust the details without retyping them.

### Quick Add shortcuts

Start with a title, then add a date, a time or any of these shortcuts. Tap **?** in Quick Add for examples in **English** or **Russian**.

#### Event details

| Symbol | What it does | Example |
| :---: | :---: | :---: |
| `@` | Sets the location. Use quotes for a name with spaces. | `@Club` or `@"Room 204"` |
| `#` | Picks an existing calendar by name. Leave it out to use your default. | `#Work` |
| `!` | Adds a reminder before the event. Repeat it for a second alert. | `!1h !10m` |
| `//` | Puts everything that follows in the notes. Use it last. | `// Bring the slides` |

**Try them together** on a calendar named Work.

`Demo fri 14:00 @"Room 204" #Work !1h !10m // Bring the slides`

You’ll get reminders at **13:00** and **13:50** for Friday’s demo. The title stays **Demo**.

<details>
<summary><strong>Dates and weekdays</strong></summary>

Use `tod` for **today** and `tmr` for **tomorrow**. For example, `Dentist tmr 15:00` and `Dentist tomorrow 15:00` mean the same thing. In Russian, use `сегодня`, `завтра` or `послезавтра` (the day after tomorrow).

| Day | English | Русский |
| :---: | :---: | :---: |
| Monday | `mon` | `пн`, `пон` |
| Tuesday | `tue`, `tues` | `вт` |
| Wednesday | `wed` | `ср` |
| Thursday | `thu`, `thur`, `thurs` | `чт`, `чет` |
| Friday | `fri` | `пт`, `пят` |
| Saturday | `sat` | `сб`, `суб` |
| Sunday | `sun` | `вс`, `вск`, `воскр` |

- **Once:** `Run fri 08:00` picks the nearest Friday, including today. If today is Friday, `Run next fri 08:00` skips to next week.
- **Every week:** `Run Fridays 08:00` repeats on Fridays. List several days with `Run mon wed fri 08:00`.
- **Day groups:** `Run weekdays 08:00` covers Monday through Friday. Use `weekends` for Saturday and Sunday.

</details>

<details>
<summary><strong>Times and reminders</strong></summary>

| Meaning | English | Русский | Example |
| :---: | :---: | :---: | :---: |
| Minutes | `m`, `min`, `mins` | `м`, `мин` | `Call in 20m` starts 20 minutes from now |
| Hours | `h`, `hr`, `hrs` | `ч` | `Hike sat 09:00 for 1h30m` ends at 10:30 |
| Days before | `d` | `д`, `дн` | `Flight tue 12:00 !1d` reminds you on Monday at noon |

</details>

<details>
<summary><strong>Month abbreviations</strong></summary>

Put the day first, as in `Exam 15 sep 09:00` or `Экзамен 15 сент 09:00`.

| Months | English | Русский |
| :---: | :---: | :---: |
| Jan–Mar | `jan`, `feb`, `mar` | `янв`, `фев` or `февр`, `мар` |
| Apr–Jun | `apr`, `may`, `jun` | `апр`, `май`, `июн` |
| Jul–Sep | `jul`, `aug`, `sep` or `sept` | `июл`, `авг`, `сен` or `сент` |
| Oct–Dec | `oct`, `nov`, `dec` | `окт`, `ноя` or `нояб`, `дек` |

</details>

<details>
<summary><strong>English examples</strong> (dates, times and repeating events)</summary>

| When | Type | Result |
| :---: | :---: | :---: |
| Tomorrow | `Dentist tmr 15:00` | Tomorrow at 15:00 |
| From now | `Call in 30m` | Starts in 30 minutes |
| Duration | `Lunch tomorrow 12:00 for 45m` | Tomorrow from 12:00 to 12:45 |
| Time range | `Exam 15.12 09:00-11:00` | December 15 from 09:00 to 11:00 |
| Date range | `Conference 10.07-12.07` | All day, July 10 through 12 |
| Daily | `Standup daily 09:30 for 15m` | Every day from 09:30 to 09:45 |
| Weekly | `Gym weekly mon wed fri 18:00` | Mondays, Wednesdays and Fridays at 18:00 |
| Every other week | `Review every 2 weeks tue 10:00` | Every other Tuesday at 10:00 |
| Yearly | `Mia's birthday 24.05 yearly` | All day on May 24 each year |

If a date like `03/04` is ambiguous, spell out the month. Check the preview before saving.

</details>

<details>
<summary><strong>Русский</strong> (даты, время и повторения)</summary>

| Когда | Пример | Результат |
| :---: | :---: | :---: |
| Завтра | `Стоматолог завтра 15:00` | Завтра в 15:00 |
| От текущего времени | `Созвон через 30м` | Через полчаса |
| Длительность | `Обед завтра полдень на 45м` | Завтра с 12:00 до 12:45 |
| Интервал | `Экзамен 15.12 09:00-11:00` | 15 декабря с 09:00 до 11:00 |
| Каждую неделю | `Зал пн ср пт 18:00` | По понедельникам, средам и пятницам в 18:00 |
| Каждый год | `День рождения Мии 24.05 ежегодно` | 24 мая на весь день |

**Все символы в одной строке**

`Встреча пт 14:00 @"Зал 2" #Работа !30м // Взять ноутбук`

Встреча пройдёт в пятницу в 14:00 в зале 2. Напоминание сработает в 13:30. Вместо `#Работа` укажите название своего календаря.

</details>

## Make the most of a gap

Your work meeting ends at 17:30 and training starts at 18:00. Tap the gap in **Day** or **Week** view. The teal **+** fills the 30 minutes you have free.

<p align="center">
  <img src="docs/readme/gap.png" width="100%" alt="A teal plus fills the 17:30–18:00 gap between Work Meeting and Training. Quick Add carries those times into Walk to the gym." />
</p>

Tap **+**, type `Walk to the gym` and save. Feyrel fills in the date, start time and end time for you.

## Make it yours

Feyrel follows your phone’s theme by default. Dark mode pairs an Obsidian background with Teal controls and Mint highlights. Open **Settings → Appearance** to switch themes, choose your own colors or enlarge the interface.

The launcher icon has its own colors. The Feyrel preset uses a Mint calendar on Deep Teal. Choose **Lines** or **Dots**, pick a background and symbol color, then tap **Apply**.

<p align="center">
  <img src="docs/readme/appearance.png" width="40%" alt="Appearance settings with the system theme, Teal accent and Obsidian background selected" />&nbsp;
  <img src="docs/readme/icon.png" width="49%" alt="Feyrel launcher icon with a Mint calendar and matching lines on Deep Teal" />
</p>

## Your calendar, your storage

Keep everything on your phone or enable end-to-end encrypted sync with Dropbox, Nextcloud or WebDAV.

For a private backup, save an encrypted `.fcb` file. To share events with another calendar app, import or export an `.ics` file (unencrypted).

## Download and installation

Feyrel Calendar runs on **Android 8.0 or newer**. Download the APK from [GitHub Releases](https://github.com/feyrel/calendar/releases) and open it on your phone. Android may ask you to allow installation from your browser or file manager.

To check the download on Linux, put the APK and its matching checksum in the same directory and run `sha256sum -c feyrel-calendar-0.2.0.apk.sha256`. With Android SDK Build Tools, run `apksigner verify --print-certs feyrel-calendar-0.2.0.apk` and compare the certificate SHA-256 digest with the release signing fingerprint below.

```text
94101f80ed3524c037add7b1ffece2c01a80c9e94b6a99b0bc933c4708303991
```

## Privacy and security

The local database relies on Android’s app sandbox and device protection. Your sync provider can see file sizes and access times. Keep a copy of your passphrase in a safe place. There is no password reset for encrypted data.

Read [what encryption protects](docs/THREAT_MODEL.md) or [report a security issue privately](SECURITY.md).

## Building from source

With Docker Compose installed, run `docker compose run --rm builder ./gradlew :app:assembleDebug` from the repository root. See the [build guide](docs/BUILDING.md) for setup, testing and device installation, or explore the [architecture](docs/ARCHITECTURE.md).

## Feedback and contributions

I’d love to hear what works for you, what gets in the way and what you wish Feyrel could do. For feedback or general questions, email [feyrel@proton.me](mailto:feyrel@proton.me).

[Report a bug](https://github.com/feyrel/calendar/issues/new?template=bug-report.yml) or [suggest a feature](https://github.com/feyrel/calendar/issues/new?template=feature-request.yml). I welcome issues in both English and Russian.

See the [contribution guide](CONTRIBUTING.md) for bug fixes, new features, translations and documentation.

### Support development

If Feyrel saves you time, you can help fund its development with a donation.

<p align="center">
  <a href="https://ko-fi.com/feyrel"><img src="docs/readme/kofi.svg" height="42" alt="Support Feyrel on Ko-fi" /></a>
  <a href="https://buymeacoffee.com/feyrel"><img src="docs/readme/coffee.svg" height="42" alt="Buy Feyrel a coffee" /></a>
  <a href="docs/readme/bitcoin.md"><img src="docs/readme/btc.svg" height="42" alt="Donate Bitcoin (BTC)" /></a>
  <a href="docs/readme/monero.md"><img src="docs/readme/xmr.svg" height="42" alt="Donate Monero (XMR)" /></a>
</p>

## License

Feyrel Calendar is free software under the [GNU General Public License, version 3 or later](LICENSE). See [NOTICE](NOTICE) for attribution and third-party licenses.
