# MediaTok for Android

MediaTok is a modern, privacy-focused Telegram client for Android with built-in AI tools, 4K visual profile & avatar sync, dark Tonkeeper wallet (`TonAPI v2`), Anti-Casino & keyword shields, 1-tap MTProto/SOCKS5 proxies, and instant native APK updates.

- Repository: <https://github.com/ownersavesociety/MediaTok-Android>
- Releases: <https://github.com/ownersavesociety/MediaTok-Android/releases>
- Issues: <https://github.com/ownersavesociety/MediaTok-Android/issues>

## Key Highlights

1. **Instant Native Auto-Updater (`0s` startup check)** — checks GitHub Releases immediately on launch, shows release notes & size, downloads the matching ABI `.apk` (`arm64-v8a` / `armeabi-v7a`) with progress, verifies APK/ZIP magic bytes, and launches the Android package installer.
2. **Dark Tonkeeper Wallet (`.tonkeeper` / `.tk`)** — native dark `#10161F` / `#1D2633` wallet interface with live **TonAPI v2** on-chain balances (`Toncoin`, `USD₮ (TON)`, `Gram`, `Notcoin`) + Visual mode, `$/₽` switcher, copyable `UQ...` address pill, and 4 quick `ton://transfer` actions.
3. **Anti-Casino Shield & Keyword Filter (`.anticasino` / `.filter`)** — hides slot/casino spam (`🎰`, 1win, 1xbet, Melbet, Vulkan, Pin-Up, Vavada, freespins) and custom stop-keywords across chats, channels, and dialog previews.
4. **Built-in 1-Tap MTProto & SOCKS5 Proxies (`.proxy`)** — fetches live proxy feeds, probes TCP latency in parallel, and connects in 1 tap without external VPN profiles.
5. **Cross-Platform 4K Photo & Video Avatars + Visual Profiles (`.vis`)** — unthrottled 4K avatars, badges, secondary numbers/handles, and Discord-style profile integrations (`.integr`).
6. **Built-in Gemini AI & Chat Power Tools** — `.ai`, `.tldr`, `.tr`, `.fix`, `.tone`, voice/round-video transcription, `.autodel`, `.delme`, `.wipe`, Font Studio (80+ fonts & `.ttf` creator), and Language Studio (66 packs & full phrase editor).

## License

MediaTok for Android is free software licensed under the GNU General Public License v3.0 (`GPLv3`). See [`LICENSE`](LICENSE) for details.

## Building from Source

1. Initialize submodules:
   ```shell
   git submodule update --init --recursive
   ```
2. Configure `sdk.dir`, `ndk.dir` (`27.2.12479018`), `TELEGRAM_APP_ID`, `TELEGRAM_APP_HASH`, and signing credentials (`KEYSTORE_PASS`, `ALIAS_NAME`, `ALIAS_PASS`) in `local.properties`.
3. Build release APKs:
   ```shell
   ./gradlew TMessagesProj:assembleRelease
   ```
