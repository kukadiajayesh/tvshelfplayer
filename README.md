# TvShelfPlayer

An Android app that plays the videos on your Windows PCs and in Google Drive, on a TV, tablet or phone. It reads them over the network with Windows file sharing, so nothing has to be installed on the PC.

| Home | Series |
|---|---|
| <img src="https://github.com/user-attachments/assets/f233a0f5-a66f-4819-a1fb-e615bab6a4c7" alt="Home on a phone, with a featured film" width="240"> | <img src="https://github.com/user-attachments/assets/4cf23c6a-327e-4b7e-b2ff-f4920f562a65" alt="A series with its episodes" width="240"> |

<img src="https://github.com/user-attachments/assets/61beaa5a-da7a-414b-a9e5-5de599540f59" alt="Home with the phone on its side" width="720">

## What it does

- **Finds your videos** on every shared drive, or only in the folders you choose, on one or several PCs.
- **Sorts them** into films, series with seasons, and folders. Copies of the same film share one page.
- **Shows descriptions, pictures and ratings** from TMDB, if you add a key.
- **Remembers where you stopped,** and which subtitles and sound you chose.
- **Searches** all of it, also by voice where the device can listen.
- **Deletes** videos and folders on a PC, after asking.
- **Plays torrents** while they are still downloading, from a magnet link or a `.torrent` file, or keeps them on a list to watch later.
- **Follows your Google account,** if you set that up: the torrents to watch later, your settings, your PCs and where you stopped are the same on all your devices.
- **Plays in other apps** such as VLC, if you prefer: the ones you use most come first. For an episode, hold it and choose **Play with**.
- **Opens Google Drive** folder by folder, in **Files**, and plays the videos, music and photos in it. It is not searched, and nothing in it can be changed.
- **Explores all files** on the drives your PCs share: open, copy, move, rename and delete them, make folders, search, and save them on the device or add files from it.
- **Edits videos** in the file explorer: convert them to H.264 or H.265 and to a smaller picture, extract the sound, split them, join several, and remove noise from picture and sound. The new video lies beside the old one, which stays as it is.
- **Shows your photos** from the PCs as albums, with a slideshow, and whole albums or single photos from Google Photos. What was there the last time shows at once.

### The player

<img src="https://github.com/user-attachments/assets/8812fdba-b31b-4137-8cd1-0aae1992a64a" alt="The player with its controls open" width="720">

- Subtitles from the video or from a file beside it, and a choice of sound.
- Films in Dolby Vision can also be played as HDR10 or HDR10+, if the file has both.
- The buttons for subtitles, picture size and decoder go on to the next choice with each press. Hold one to see all of them.
- Picture size: fit, crop, or zoom up to 300%. On a phone you can pinch.
- Decoder: **HW** is the device's chip. **HW+** too, but FFmpeg opens the file. **SW** is FFmpeg in the app. **Automatic** takes HW, and FFmpeg for what the device can't open or decode, such as H.264 with 10 bits. The button shows what is in use.
- Announces the next episode and counts down to it, already at the credits if the app knows where they begin.
- Skips the recap and the intro of an episode after six seconds, unless you press Back or touch the screen. That needs chapters in the MKV file with names such as "Recap", "Intro" and "Credits". Without them the app learns: press **Next** at the credits once, and it goes on by itself there from then on. After you have skipped the intro of a show twice, it offers a button for it.
- Chooses Hindi sound if there is any, until you pick another language although there is.
- **Next** and **Previous** in the player go to the next episode, or from a film to the next one in the list of movies, each where you stopped.

| Picture size | Decoder |
|---|---|
| <img src="https://github.com/user-attachments/assets/c5451126-7330-49f2-81c0-ba06a5011809" alt="The menu for the size of the picture" width="420"> | <img src="https://github.com/user-attachments/assets/209e1e24-e355-49cc-80de-7e5b36b1a8b0" alt="The menu for the decoder, with the one in use" width="420"> |

## Set up the PC

1. Share the drive that has your videos: right-click it, then **Properties > Sharing > Advanced Sharing**.
2. Make sure your Windows account may open the share. To delete videos from the app, also tick **Change** under **Permissions**.
3. Turn on file sharing for your network, and keep the PC awake while you watch.
4. Note the PC's IP address, such as `192.168.1.20`. Many TVs cannot look up a PC by its name.

For videos the app looks through all shared drives, except hidden folders and those of Windows and its programs. That can take a while. To have it look only in some folders, open the PC in **Settings** and choose them under **Video folders**. Torrent files are only looked for in Downloads, and photos in Downloads, Pictures, Photos and DCIM.

## Build and install

You need JDK 17 and the Android SDK, platform 36. The app runs on Android 8 and later.

```bash
./gradlew :app:assembleRelease
```

The app is then at `app/build/outputs/apk/release/app-release.apk`. To install it on a TV, turn on developer options and network debugging there, and use its address:

```bash
adb connect 192.168.1.50:5555
```

```bash
adb -s 192.168.1.50:5555 install -r app/build/outputs/apk/release/app-release.apk
```

Then open **Settings > Add a PC** in the app and enter the address and your Windows account. The password is stored encrypted on the device.

Use the release build for watching. Debug builds are noticeably slower on a TV.

### Releases

Publishing a release on GitHub builds the app from its tag and adds two APKs to it, which takes a few minutes:

| File | For |
|---|---|
| `TvShelfPlayer-<tag>-tv.apk` | TVs, and older 32-bit phones |
| `TvShelfPlayer-<tag>-mobile.apk` | Phones and tablets. Smaller, for 64-bit ARM only |

Both are the same app, without any of the settings below. Raise `versionCode` and `versionName` in `app/build.gradle.kts` before a release.

#### The signing key

Releases are signed with the key in `release.jks`. The file is in Git, its password is not. Put the password into `signing.properties` in the folder of the project, which Git ignores:

```properties
password=the password
```

From then on `assembleRelease` signs with that key on your computer too. Without the file it uses your debug key. GitHub needs the password once, as a secret:

```bash
sed -n 's/^password=//p' signing.properties | tr -d '\n' | gh secret set RELEASE_KEYSTORE_PASSWORD
```

> [!IMPORTANT]
> Keep the password somewhere safe, such as in a password manager, and never put it into Git: with it, anybody can sign apps as you. Without it you can no longer update the app on your devices.

Android only updates an app that is signed with the same key. After a change of key, uninstall the app on each device first, which also removes its settings there.

For a fork, delete `release.jks` and make your own, with a long random password:

```bash
keytool -genkeypair -keystore release.jks -alias release -keyalg RSA -keysize 4096 -validity 10950 -dname "CN=TvShelfPlayer"
```

### Optional: build in your settings

Copy `connection.properties.example` to `connection.properties` and fill in what you need. Git ignores that file.

| Line | What it is for |
|---|---|
| `host`, `username`, `password` | The PC, so that nothing has to be typed on the TV |
| `shares` | Only these shares, separated by commas. Empty finds every shared drive |
| `tmdb_token` | Descriptions, pictures and ratings from [TMDB](https://www.themoviedb.org/settings/api) |
| `gemini_key` | Tidier titles from unclear file names, with [Gemini](https://aistudio.google.com/apikey) |
| `keys_file` | Another file with any of these lines |

> [!WARNING]
> Everything in this file ends up inside the app. Do not give that APK to anybody else.

### Optional: Google Drive and Google Photos

Signing in needs a Google Cloud project of your own, with the Drive API turned on and an Android OAuth client for the package `com.tv.shelf.player` and the fingerprint of your signing key. Under [Data access](https://console.cloud.google.com/auth/scopes), add `https://www.googleapis.com/auth/drive.readonly` and `https://www.googleapis.com/auth/photospicker.mediaitems.readonly`: the app asks for read-only access. New settings can take a few hours to work.

For Google Photos, also turn on the **Google Photos Picker API** in the same project. Google does not let apps look through somebody's photos or albums any more. You pick photos in Google Photos instead, on a TV by scanning a code with your phone, and the app copies those to the device: up to 500 at a time.

Or choose whole albums: turn on the **Google Photos Ambient API** too, and add `https://www.googleapis.com/auth/photosambient.mediaitems` under Data access. The app then counts as a picture frame in your Google Photos, where you choose its albums. Those photos stay there, so they need the internet. Google leaves out screenshots, documents and blurred photos, and answers 240 times a day.

### Optional: your account on all devices

With a Firebase project of your own, the app asks for a Google account when it starts, and keeps these in a Firestore database:

- the torrents to watch later, with their `.torrent` files up to 1 MB
- where you stopped in each video, which includes the file names
- your PCs: address, Windows user name and password, shares, name and video folders, so that a new device connects by itself. The password is encrypted, see below
- the design, the kind of glass, the video player, the subtitles and sound you chose, and how files are sorted

The free plan of Firebase is enough. You need to do this once:

1. Open the [Firebase console](https://console.firebase.google.com) and create a project. If you made a Google Cloud project for Google Drive, choose **Add Firebase to Google Cloud project** and pick that one: Google allows the package and fingerprint of an app in only one project. Analytics is not needed.
2. Add an **Android app** with the package name `com.tv.shelf.player` and the SHA-1 fingerprint of your [signing key](#the-signing-key). This shows it:

   ```bash
   keytool -list -v -keystore release.jks -alias release | grep SHA1
   ```

3. Download `google-services.json` and put it into the folder `app`. Git ignores it there.
4. Under **Authentication > Sign-in method**, turn on **Google** and choose a support email.
5. Under **Firestore Database**, create a database in production mode. Its location cannot be changed later.
6. Open its **Rules**, replace everything with what is in [firestore.rules](firestore.rules), and publish. They let each account reach only its own data.
7. In the [Google Cloud console](https://console.cloud.google.com/auth/audience), under **Audience**, add your Google account as a test user, or publish the app.
8. Build and install the app again on every device.

Without `google-services.json` the app works as before, and nobody is asked to sign in.

The same sign-in also asks for Google Drive and Google Photos, so set those up first, as above. If Google refuses that, or you don't want it, choose **Only the account** the second time.

- **The first time you sign in,** what is on the device and what is in the account are put together. Where both have chosen the same setting, the account wins, and for a video the newest place where you stopped.
- **A removed PC** is removed on all your devices. A change of its address, user or password reaches the others too.
- **PC passwords** are encrypted with a key made from the id of your Google account. That keeps them from somebody who only sees the database. It does not from somebody who can sign in to your Google account, or who knows its id and has the data, as an owner of the Firebase project does. For more safety, give the app a Windows account of its own on the PC, which may only open the shared drives.
- **Without internet** everything works as usual. Changes are sent the next time the app is open and online.
- **Not now** is fine too: you find the account at the top of **Settings** later. Signed in, it shows your name there and your picture on Home, and you sign out there. What is on the device stays there after that.
- **Another account** on the same device gets its own list and progress. Those of the account before leave the device, and are there again when it signs in. The PCs stay on the device, and are added to the new account too.

## Good to know

- **Deleting is permanent.** Files on a PC do not go to the recycle bin. On the pages of films and folders the app only deletes videos and folders it found, and no folder that lies right on a drive or in the folder of a Windows account. In **Files** it deletes whatever you choose, after saying exactly what that is, but not what Windows itself needs, and never anything in Google Drive.
- **Copying** from one drive to another on the same PC happens on the PC. Between two PCs it goes through your device, so a cable is faster than Wi-Fi. A file only gets its name once it is complete, so nothing is lost if you stop it.
- **Torrents** are also shared with others while you watch, and they can see the address of your network. The video is deleted from the device when you leave the page. It needs as much free space as the video is large. On a TV the easiest way is to put the `.torrent` file in the Downloads folder of a PC. Only open what you are allowed to watch.
- **Slow right after installing:** Android compiles an app only when the device rests, and until then a TV moves about ten times slower. To have it done at once: `adb shell cmd package compile -m speed-profile -f com.tv.shelf.player`. It takes about a minute.
- **Preferred theme** in Settings is glass, solid panels or Material. Glass is frosted, which blurs what is behind a panel, or liquid, which is clearer and bends it deep into the edges. Both need Android 12; before Android 13 liquid glass is only clear, with bright edges. Phones only have it if they say they are fast enough. A TV always does; if moving around feels slow there, choose solid panels. Over a playing film, TVs always get solid panels.
- **Editing videos** happens on your device, which reads from the PC and writes back to it, and needs no room for that. Splitting, extracting AAC sound and joining parts of the same video only copy, which is quick and loses nothing. Whatever needs a new picture can take as long as the video is, or longer, on a TV above all. Only the first sound track is kept, no subtitles from inside the video, and HDR becomes a normal picture.
- **HW+** is for odd files that HW can't play properly. It can't open HDR films, and some kinds of sound. Then the player goes back to automatic.
- **SW** is slow. Use it for videos with wrong colors or a broken picture. Many TVs are too weak for 1080p with it. With less than 3 GB of memory it takes nothing larger than that.
- Without a [signing key](#the-signing-key) of your own, the release build is signed with the debug key.

## Development

Kotlin and Jetpack Compose, with Media3 for playing and editing videos, smbj for Windows file sharing and libtorrent4j for torrents.

| Folder in `app/src/main/kotlin/com/tv/shelf/player` | What is in it |
|---|---|
| `ui` | All screens, for TV, tablet and phone |
| `player` | The player, and playing in other apps |
| `data` | The library, films and series, progress, settings |
| `smb` | Reading and deleting files on a PC |
| `files` | The file explorer: copying, moving, saving |
| `edit` | Converting, splitting, joining and cleaning videos |
| `gdrive` | Google sign-in and Google Drive |
| `photos` | The photo gallery and Google Photos |
| `movies` | TMDB, Gemini and search |
| `torrent` | Downloading and reading torrents |
| `account` | Signing in, and keeping devices the same with Firestore |

Run the tests:

```bash
./gradlew :app:testDebugUnitTest
```

Some of them talk to a real file server, and are skipped unless `SMB_TEST_HOST`, `SMB_TEST_USER` and `SMB_TEST_PASSWORD` are set. Those that change files also need `SMB_TEST_SHARES`, with two shares such as `D,Media`. They work in a new folder there and remove it afterwards.

## Credits

Descriptions, pictures and ratings come from TMDB. This product uses the TMDB API but is not endorsed or certified by TMDB.

The liquid glass is a port of [Liquid Glass UI](https://liquidglass.onemorethink.dev) by bilalgursen to Android, under the MIT license. The notices are in [licenses/liquid-glass.txt](licenses/liquid-glass.txt).

FFmpeg comes with [NextLib](https://github.com/anilbeesetti/nextlib) by anilbeesetti, under the GPL 3.0.
