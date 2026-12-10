<p align="center">
  <img src="docs/hero.svg" alt="Photo Sorter on an Android phone: tapping Date scans the folder and shows a plan, Go writes each step to a journal and moves photos into month, day and No Date folders, and Undo puts every file back" width="100%">
</p>

<div align="center">

[![Latest release](https://img.shields.io/github/v/release/atanucsejgec/Photo-Sorter-Android?style=for-the-badge&label=Photo%20Sorter&color=22D3EE)](https://github.com/atanucsejgec/Photo-Sorter-Android/releases/latest)
![Android](https://img.shields.io/badge/Android-11%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-2.4.21-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)
![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-2026.02.01-4285F4?style=for-the-badge&logo=jetpackcompose&logoColor=white)
![Offline](https://img.shields.io/badge/Internet-Not%20needed-22D3EE?style=for-the-badge)
[![License](https://img.shields.io/badge/License-MIT-00C87A?style=for-the-badge)](LICENSE)

**Sort the photos and videos on your Android phone into tidy folders, with an Undo for every sort**

<a href="https://github.com/atanucsejgec/Photo-Sorter-Android/releases/latest/download/Photo-Sorter.apk"><img src="docs/download.svg" alt="Download the Android APK" width="222"></a>

[⬇️ Download APK](https://github.com/atanucsejgec/Photo-Sorter-Android/releases/latest/download/Photo-Sorter.apk) • [📦 All Releases](https://github.com/atanucsejgec/Photo-Sorter-Android/releases) • [🐛 Report Bug](https://github.com/atanucsejgec/Photo-Sorter-Android/issues/new) • [💡 Request Feature](https://github.com/atanucsejgec/Photo-Sorter-Android/issues/new)

</div>

> [!NOTE]
> This is an early release. Sorting by date and by type, and Undo, were tried on an Android emulator, and the sorting rules have 71 automated tests. Try it on a small test folder first.

---

## 📱 Screenshots

<div align="center">
  <table style="width:100%">
    <tr>
      <td width="25%" align="center"><img src="docs/screenshots/home.png" width="200" alt="Home screen"/></td>
      <td width="25%" align="center"><img src="docs/screenshots/summary.png" width="200" alt="Summary before sorting"/></td>
      <td width="25%" align="center"><img src="docs/screenshots/done.png" width="200" alt="Done screen"/></td>
      <td width="25%" align="center"><img src="docs/screenshots/history.png" width="200" alt="History after an undo"/></td>
    </tr>
    <tr>
      <td align="center"><b>Pick a way to sort</b></td>
      <td align="center"><b>See the plan first</b></td>
      <td align="center"><b>Done, with Undo</b></td>
      <td align="center"><b>History</b></td>
    </tr>
  </table>
</div>

---

## ✨ Features

### 🗂️ Eight ways to sort

| Mode | What it does |
| --- | --- |
| **Date** | Year and month folders, with a day folder for days with 3 or more files. Days with 11 or more photos can be given a name first |
| **Preview** | Shows one file at a time; tap a folder to move it there |
| **Events** | Finds trips and days out from the gaps in time between photos. Name, merge, split or skip each one |
| **Location** | Country and city folders, from the place saved in the photo. Uses a city list inside the app |
| **Camera** | One folder for each phone or camera |
| **Type / source** | Camera photos, screenshots, WhatsApp, videos and other |
| **Extension** | Every file, by its type: PDF, APK, ZIP and so on |
| **Date (all files)** | Every file, by year and month |

### 📅 Date folders that make sense

<p align="center"><img src="docs/date.svg" alt="Date mode: one or two files from a day go loose in the month folder, three or more get their own day folder, and files with no date go to No Date" width="100%"></p>

* Reads the date from the photo or video itself, or else from its file name
* Uses a day folder you already have, even if you gave it a name

### 🛟 Safe by design

<p align="center"><img src="docs/undo.svg" alt="Every move is written to a journal before it happens and marked done after, so Undo can bring each file back even if the run was interrupted" width="100%"></p>

* **You see the plan first.** Nothing moves until you press **Go** (in Preview, each tap on a folder moves that file at once)
* **Your files are never deleted or overwritten.** If a name is taken, the file becomes `name (1).jpg`
* **Undo any sort** from the History screen, even one that was interrupted
* **Undo survives a reinstall**, because its records are kept on the phone's storage

### 🔒 Private

* The app has **no internet permission**, so nothing can leave your phone

### 🔔 Works in the background

* Long sorts keep running with the screen off, with a progress notification

---

## ⬇️ Download & Install

1. On your phone (Android 11 or newer), [download Photo-Sorter.apk](https://github.com/atanucsejgec/Photo-Sorter-Android/releases/latest/download/Photo-Sorter.apk)
2. Open the file and tap **Install**. If Android says it can't install unknown apps, tap **Settings** and allow it for your browser
3. Open the app and switch on **All files access** when it asks

---

## 🔨 Build from Source

**You need**

* [Android Studio](https://developer.android.com/studio) with Android SDK 36
* JDK 17 or newer (Android Studio includes one)
* A phone with Android 11 or newer

**With Android Studio:** clone the repository, open the folder, connect your phone and press **Run**.

**From a terminal:**

```bash
git clone https://github.com/atanucsejgec/Photo-Sorter-Android.git
cd Photo-Sorter-Android
export ANDROID_HOME=~/Android/Sdk    # where your Android SDK is
./gradlew :core:test                 # run the tests
./gradlew :app:installDebug          # install on the connected phone
```

If the released app is already on the phone, uninstall it first: the two are signed with different keys.

---

## 🛠️ Tech Stack

| Part | Used |
| --- | --- |
| Language | Kotlin 2.4.21 |
| Screens | Jetpack Compose, Material 3 |
| Background work | Foreground service, Kotlin coroutines |
| Photo info | AndroidX ExifInterface, and a small built-in reader for MP4 tags |
| Records and settings | JSON with kotlinx.serialization |
| Tests | JUnit 4 |
| Build | Gradle 9.9.0, Android Gradle Plugin 9.5.1 |

---

## 🏗️ Architecture

All the sorting rules are in `core`, which is plain Kotlin with no Android code, so they can be tested on a computer. `app` holds the screens and the Android parts.

```mermaid
flowchart LR
    UI["Compose screens"] --> Jobs["Jobs<br/>one job at a time"]
    Jobs --> Service["JobService<br/>notification"]
    Jobs --> Scan["Scanner<br/>finds the files"]
    Reader["MediaReader<br/>dates, camera, place"] --> Plan
    Scan --> Plan["Sorting mode<br/>makes a plan"]
    Plan --> Summary{"Summary<br/>Go?"}
    Summary -->|Yes| Exec["Executor<br/>moves the files"]
    Exec <--> Journal["RunJournal<br/>writes each step"]
    Journal --> Undo["Undo<br/>puts files back"]
```

---

## 📁 Project Structure

```
Photo-Sorter-Android/
├── core/                      # Sorting rules, plain Kotlin
│   └── src/
│       ├── main/kotlin/…/core/
│       │   ├── Scanner.kt     # Finds the files in a folder
│       │   ├── DateMode.kt    # Date mode
│       │   ├── PlanModes.kt   # Type, Camera and Location modes
│       │   ├── FileModes.kt   # Extension and Date (all files) modes
│       │   ├── Events.kt      # Events mode
│       │   ├── Preview.kt     # Preview mode
│       │   ├── Geo.kt         # Nearest city, offline
│       │   ├── Journal.kt     # Records each step
│       │   ├── Executor.kt    # Moves the files
│       │   └── Undo.kt        # Puts them back
│       └── test/              # 71 tests
└── app/                       # Android app
    └── src/main/kotlin/…/photosorter/
        ├── MainActivity.kt    # Chooses which screen to show
        ├── data/              # Photo info, settings, gallery refresh
        ├── job/               # Background work
        └── ui/                # Compose screens
```

---

## 🔑 Permissions

| Permission | Reason |
| --- | --- |
| MANAGE_EXTERNAL_STORAGE | Move photos and videos between folders |
| FOREGROUND_SERVICE, FOREGROUND_SERVICE_SPECIAL_USE | Keep a long sort running in the background |
| POST_NOTIFICATIONS | Show the progress notification |
| WAKE_LOCK | Keep working with the screen off |

---

## 📖 How to Use

1. Open the app and tap **Choose a folder**
2. Switch on **Include subfolders** if you want them sorted too
3. Tap a way to sort, such as **Date**
4. Check the summary. **Show all moves** lists every file
5. Tap **Go**

**To undo:** tap **Undo** on the Done screen, or open **History** and tap **Undo** on any sort. If a newer sort is in the way, undo that one first.

---

## 🖼️ Supported Formats

* **Photos:** JPG, JPEG, PNG, HEIC, HEIF, WebP
* **Videos:** MP4, MOV, 3GP, MKV
* **Any file:** the Extension, Date (all files) and Preview modes

---

## ❓ FAQ

**Q: Why does it need "All files access"?**
Android only lets an app move files between any folders with this permission. The app has no internet permission, so it can't send them anywhere.

**Q: Some photos went to "No Date". Why?**
They have no date inside them or in their file name. Photos sent through chat apps often lose it.

**Q: Some photos stayed where they were in Location mode. Why?**
They have no place saved in them, or the place is more than 200 km from any city in the list.

**Q: Where are the Undo records?**
In the hidden folder `.PhotoSorter/runs` on your phone's storage. If you delete it, earlier sorts can't be undone.

---

## 👨‍💻 Developer

<div align="center">

**Atanu Biswas**

[![GitHub](https://img.shields.io/badge/GitHub-181717?style=for-the-badge&logo=github&logoColor=white)](https://github.com/atanucsejgec)
[![LinkedIn](https://img.shields.io/badge/LinkedIn-0A66C2?style=for-the-badge&logo=linkedin&logoColor=white)](https://www.linkedin.com/in/atanu-biswas-58aa0b28b/)
[![Instagram](https://img.shields.io/badge/Instagram-E4405F?style=for-the-badge&logo=instagram&logoColor=white)](https://www.instagram.com/atanubiswas7450/)

</div>

---

## 🤝 Contributors

<div align="center">

[![Contributors](https://contrib.rocks/image?repo=atanucsejgec/Photo-Sorter-Android)](https://github.com/atanucsejgec/Photo-Sorter-Android/graphs/contributors)

</div>

---

## 📄 License

The code is released under the [MIT License](LICENSE). Copyright (c) 2026 Atanu Biswas.

The app also includes:

* City names and places from [GeoNames](https://www.geonames.org/), licensed under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/), cut down to country, city and coordinates
* Icons from [Lucide](https://lucide.dev/), under the [ISC License](app/src/main/assets/lucide-LICENSE.txt), converted to Android drawables

---

## 🙏 Acknowledgements

* GeoNames
* Lucide
* Jetpack Compose

---

<div align="center">

⭐ If you find this app useful, please star the repository! ⭐

[⬇️ Download APK](https://github.com/atanucsejgec/Photo-Sorter-Android/releases/latest/download/Photo-Sorter.apk) • [📦 All Releases](https://github.com/atanucsejgec/Photo-Sorter-Android/releases) • [🐛 Report Bug](https://github.com/atanucsejgec/Photo-Sorter-Android/issues/new)

</div>

<p align="center">
  <img src="https://capsule-render.vercel.app/api?type=waving&color=0:22D3EE,100:7F52FF&height=120&section=footer&animation=fadeIn" width="100%"/>
</p>
