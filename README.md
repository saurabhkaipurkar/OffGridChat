# OffGridChat

An Android chat app that works **without internet, a SIM card or any server**. Phones talk directly over Bluetooth, and nearby devices can pass encrypted messages along for each other.

![Platform](https://img.shields.io/badge/platform-Android%208.0%2B-3DDC84)
![Kotlin](https://img.shields.io/badge/Kotlin-2.4-7F52FF)
![UI](https://img.shields.io/badge/UI-Jetpack%20Compose-4285F4)

<!-- Screenshots: put images in docs/screenshots and uncomment this block.
| Chats | Group info | Voice call |
|---|---|---|
| <img src="docs/screenshots/chats.png" width="240"> | <img src="docs/screenshots/group-info.png" width="240"> | <img src="docs/screenshots/call.png" width="240"> |
-->

## Features

- **Direct chat** with sending, delivered, read and failed states
- **Mesh relay:** messages can travel through other phones that can't read them
- **Group chat** for up to 16 people, where the creator can add and remove members
- **One-to-one voice calls** with a full-screen call screen, mute, speaker and missed-call notifications
- **Privacy controls:** connection approval, blocking, and switches for read receipts, online status and notification previews
- **Auto-reconnect** and background listening through a foreground service
- **Chat history sharing** through the Android share sheet
- **Glass-style UI** with light and dark themes, custom accent colors and a backdrop blur built without a blur library

## How it works

```mermaid
flowchart LR
    A[Phone A] <-->|Bluetooth RFCOMM| B[Phone B<br/>relay]
    B <-->|Bluetooth RFCOMM| C[Phone C]
    A -. end-to-end encrypted message .-> C
```

1. Each phone creates its own identity key pair. Its node ID is derived from the public key.
2. When two phones connect, each proves that it holds its private key by signing a fresh challenge.
3. Messages are encrypted for the recipient and signed by the sender. A relay can see who is writing to whom, but not the message itself.
4. Messages are stored locally with Room, and delivery and read receipts update their status.

### Security

| Purpose | Used |
|---|---|
| Identity key storage | Encrypted with an Android Keystore key |
| Key agreement | ECDH on secp256r1, with HKDF-SHA256 |
| Encryption | AES-256-GCM |
| Packet signatures | ECDSA with SHA-256 |
| Group messages | Encrypted and signed separately for each member |
| Voice calls | A new random AES-256 key for every call, with replay protection |

### Voice calls

Audio is captured at 16 kHz and compressed with an IMA ADPCM codec written in Kotlin. Each direction needs about 64 kbit/s before encryption. A small playback buffer smooths out uneven Bluetooth delivery and skips old audio after a stall, so delay doesn't keep growing.

## Tech stack

- **Kotlin**, coroutines and Flow
- **Jetpack Compose** and Material 3
- **Hilt** for dependency injection
- **Room** and **DataStore** for local storage
- **Navigation Compose**
- Android Bluetooth Classic, `AudioRecord` and `AudioTrack`

## Project structure

```text
app/src/main/java/com/saurabh/offgridchat/
├── core/         Bluetooth connections, routing and packet handling
├── protocol/     Packet format, handshake, group messages, call audio format
├── crypto/       Identity keys and encryption
├── call/         Call state, audio, notifications and call screen activity
├── database/     Room entities, DAOs and migrations
├── repository/   Data access and delivery rules
├── viewmodel/    Screen state
├── screens/      Compose screens
└── ui/           Theme and shared components
```

## Build and run

You need a recent Android Studio, Android SDK 37.1 and **at least two physical phones** with Android 8.0 or newer. Use three phones to try mesh relay.

```bash
git clone https://github.com/saurabhkaipurkar/OffGridChat.git
```

Open the project in Android Studio and run the `app` configuration on each phone. Allow the Bluetooth permissions, then open **Nearby** to find the other phone.

Run the unit tests with:

```bash
./gradlew :app:testDebugUnitTest
```

<details>
<summary>Signing a release build</summary>

Add these lines to `local.properties`, which Git ignores. Without them, release builds use the debug key.

```properties
RELEASE_STORE_FILE=app/your-key.jks
RELEASE_STORE_PASSWORD=your-store-password
RELEASE_KEY_ALIAS=your-key-alias
RELEASE_KEY_PASSWORD=your-key-password
```

</details>

## Known limitations

- Voice calls need a direct Bluetooth connection. They are not relayed, and there are no group calls.
- Range and call quality depend on the phones and on walls or interference between them.
- Messages use long-term identity keys, so there is no forward secrecy yet.
- The cryptography has not been independently audited. Don't rely on the app for high-risk communication.

## Author

**Saurabh Kaipurkar** · [GitHub](https://github.com/saurabhkaipurkar)
