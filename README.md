# CloudNode for Android

CloudNode is an Android VPN client for connecting to the CloudNode service.

## How it works

- Start or stop the VPN connection with the main connection button.
- Temporary access is granted only after a rewarded advertisement is successfully completed.
- Temporary access limits are enforced by the CloudNode service.
- Premium access is purchased in the official CloudNode Telegram bot; the Android app opens the bot instead of processing payments itself.
- Connection status and traffic information are shown in the app.

## Project and source code

This repository contains the Android application source code and its build workflows.

CloudNode uses and adapts open-source software. The application includes code derived from **NekoBox for Android** and related projects. Their names and copyrights are retained here only for accurate source attribution and license compliance; the Android product is branded as CloudNode.

## Open-source licenses and acknowledgements

The main project license is **GNU General Public License v3.0 or later**. See [LICENSE](LICENSE) for the complete license text and original copyright notice.

Important upstream projects and components:

- [NekoBox for Android](https://github.com/MatsuriDayo/NekoBoxForAndroid) — upstream Android application code.
- [SagerNet](https://github.com/SagerNet) — Android networking and VPN components.
- [sing-box](https://github.com/SagerNet/sing-box) — proxy and networking core.
- [Yacd-meta](https://github.com/MetaCubeX/Yacd-meta) — web dashboard component.

Third-party libraries and native components may have their own licenses. Their license notices are included with the corresponding source or in the application's open-source license information.

## Build

The Android project is built with Gradle and GitHub Actions. The CloudNode release workflow produces an Android APK. Release signing must use a persistent CloudNode-owned signing key; the upstream project's keystore must not be reused.

## Service

- Website: [cloudnodes.ru](https://cloudnodes.ru)
- Premium access and support: [CloudNode Telegram bot](https://t.me/CloudNodeBot)

