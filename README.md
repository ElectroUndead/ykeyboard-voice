> **Status:** Morphe patches for Yandex Keyboard (offline TinyASR voice input, signature spoof, privacy fixes). Built on the [Nyandex](https://github.com/Ser1-1y/nyandex) skeleton (GPL-3.0, see NOTICE); internal packages renamed to `dev.electroundead.ykeyboardvoice`, music patches removed.

**English** | [Русский](README.ru.md)

# YKeyboard Voice

[![Total downloads](https://img.shields.io/github/downloads/ElectroUndead/ykeyboard-voice/total?label=downloads)](https://github.com/ElectroUndead/ykeyboard-voice/releases)
[![Latest release downloads](https://img.shields.io/github/downloads/ElectroUndead/ykeyboard-voice/latest/total?label=latest%20release)](https://github.com/ElectroUndead/ykeyboard-voice/releases/latest)

> [!WARNING]
> **Experimental.** The patches are only tested on the listed Yandex Keyboard versions.

Patches for Yandex Keyboard for [Morphe](https://morphe.software). Offline TinyASR voice input is in development.

Yandex Keyboard:
- Telemetry removal
- Online features you can switch off one by one
- Hidden promo
- Deleting downloaded themes

YKeyboard Voice is not affiliated with Yandex or Morphe. Based on the Nyandex skeleton (GPL-3.0).

## How to use

Add to Morphe Manager as a patch source:

<a href="https://morphe.software/add-source?github=ElectroUndead/ykeyboard-voice">
  <img src=".github/assets/add-to-morphe.svg" alt="Add to Morphe" height="48">
</a>

- Keep **Spoof app signature** enabled.
  Without it Yandex ID login fails with "application signature mismatch".

### Supported versions

| App | Versions |
|---|---|
| Yandex Keyboard (`ru.yandex.androidkeyboard`) | `132.6`, `132.9`, `134.3` |

Only those versions are tested on.

## Patches

<!-- PATCHES_START EXPANDED -->
> **15 patches** across **1 app** (regenerated on release)

| # | App | Patches | Version | Package |
|---|---|---|---|---|
| 1 | Yandex Keyboard | 15 | `132.6`, `132.9`, `134.3` | [`ru.yandex.androidkeyboard`](https://play.google.com/store/apps/details?id=ru.yandex.androidkeyboard) |
<!-- PATCHES_END -->

## Notes

### Yandex Keyboard

- **Online features**: with all patches on, the keyboard doesn't access the network at all, because the app loses its internet permission.
- **Delete themes**: removes themes downloaded by accident.

## Building

Requirements: JDK 17 or newer and the Android SDK (`ANDROID_HOME`).

```bash
./gradlew :patches:buildAndroid
```

### Tests

```bash
YK_APK=/path/to/keyboard/base.apk ./gradlew :patches:test --tests '*YandexKeyboardPatchApplyTest*' --rerun
```

## License

GPLv3, see [LICENSE](LICENSE). Built from the
[Morphe patches template](https://github.com/MorpheApp/morphe-patches-template); see
[NOTICE](NOTICE) for the Morphe project's name restriction. «Подменить подпись приложения» uses
the signature spoof of the Morphe patches library.
