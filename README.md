# Anand_PB_Storage for Android

Your Telegram account as a drive on Android phones and tablets — the same drive as the PC app.

- **Shows up in the Files app** (and in every app's "pick a file" screen) as *Anand_PB_Storage*. Other apps can open, save, rename, move and delete files there. Files stream from Telegram on demand, so big videos start playing straight away.
- **Same files as the PC**: it reads and writes the PC app's index (pinned `teledisco-indice.json` in the storage channel) and merges changes from both sides the same way the PC does.
- **Download big files and whole folders** to the phone, keeping the folder structure, or **keep them offline** inside the app. Big files are split in parts below 2 GB, exactly like the PC, and downloads resume if the connection drops.
- **Sync chats**: brings files you already have in Saved Messages, groups and channels into the `Telegram` folder (nothing is re-uploaded).
- **Camera backup**, **auto-sync every 15 minutes**, **Wi-Fi only**, **local cache limit**, **preview cache**, **English / Português**.
- **Tablets**: side navigation rail and a two-pane Files screen on large screens.

## Get the APK (no Android Studio needed)

The app is built automatically by GitHub (free):

1. Create a free account at **github.com** and a **private** repository (for example `AnandPBStorage`).
2. Upload this project to it (everything in this folder, including the hidden `.github` folder).
3. In the repository go to **Settings → Secrets and variables → Actions** and add
   - `KEYSTORE_B64` and `KEYSTORE_PASSWORD` — your app signing key (base64 of the .jks file, and its password). Keep a backup of the key: updates only install over the app when they are signed with the same key.
   - Optional: `TG_API_ID` and `TG_API_HASH` — your Telegram app key from <https://my.telegram.org/apps> (*API development tools*). If you skip them, the app asks for them the first time you open it.
4. Open the **Actions** tab. The *Build Anand_PB_Storage APK* run starts by itself.
   - The **first** run also builds Telegram's library (TDLib) and takes about **1–3 hours**. Later runs take a few minutes.
5. When it finishes, open **Releases** on your phone and download `Anand_PB_Storage-1.0.N.apk`. Allow "install unknown apps" for your browser when Android asks.

Every new build is signed with the same key (from the secrets), so it installs **over** the previous one and you stay signed in.

## First start

1. (Only if you didn't add the secrets) enter your **API ID** and **API hash**.
2. Enter your phone number with country code and the code Telegram sends to your Telegram app (and your cloud password if you use two-step verification).
3. The app finds the storage channel your PC uses (marked `#teledisco-v1` in its description) and shows your files. If you never used the PC app, it creates a new private channel called *Anand_PB_Storage*.

Open the Files app → ☰ menu → **Anand_PB_Storage**.

## Works together with the PC app

- Use the PC build **Anand_PB_Storage 0.9.3** or later. It accepts the storage channel under its old or new name, and it fills in the channel access codes for chats you add to *Sync* on the phone (the phone can't read those codes itself).
- Folders = private channels: the PC app creates a channel for each new top-level folder. Files uploaded on the phone into a folder that already has a channel go straight to that channel; otherwise they go to the main storage channel and the PC moves them later.
- The index is saved to Telegram about 20 seconds after a change, and each side checks for the other's changes every minute.

## Build it yourself (optional)

Android Studio (Koala or newer), JDK 17. Put TDLib's `libtdjson.so` files in `app/src/main/jniLibs/<abi>/` (see `.github/workflows/build.yml` for how they are built), then *Build → Build APK*.

## Project layout

| Path | What it is |
|---|---|
| `core/` | Index, 3-way merge, paths — ported 1:1 from the PC app and tested against it |
| `td/`, `tg/` | Telegram (TDLib JSON interface via JNA) |
| `drive/` | The drive: upload, streaming, folder downloads, sync, camera backup, transfers |
| `provider/` | Files-app integration (`DocumentsProvider`) |
| `ui/` | Jetpack Compose screens (phone + tablet) |
