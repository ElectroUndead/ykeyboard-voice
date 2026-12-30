> **Статус:** патчи Morphe для Яндекс Клавиатуры (офлайн TinyASR, спуф подписи, приватность). Каркас взят из [Nyandex](https://github.com/Ser1-1y/nyandex) (GPL-3.0, см. NOTICE); внутренние пакеты переименованы в `dev.electroundead.ykeyboardvoice`, музыкальные патчи удалены.

[English](README.md) | **Русский**

# YKeyboard Voice

[![Всего скачиваний](https://img.shields.io/github/downloads/ElectroUndead/ykeyboard-voice/total?label=%D1%81%D0%BA%D0%B0%D1%87%D0%B8%D0%B2%D0%B0%D0%BD%D0%B8%D1%8F)](https://github.com/ElectroUndead/ykeyboard-voice/releases)
[![Скачивания последнего релиза](https://img.shields.io/github/downloads/ElectroUndead/ykeyboard-voice/latest/total?label=%D0%BF%D0%BE%D1%81%D0%BB%D0%B5%D0%B4%D0%BD%D0%B8%D0%B9%20%D1%80%D0%B5%D0%BB%D0%B8%D0%B7)](https://github.com/ElectroUndead/ykeyboard-voice/releases/latest)

> [!WARNING]
> **Экспериментально.** Патчи проверены только на перечисленных версиях Яндекс Клавиатуры.

Патчи для Яндекс Клавиатуры на базе [Morphe](https://morphe.software). Офлайн голосовой ввод TinyASR в разработке.

Яндекс Клавиатура:
- Вырез телеметрии
- Настраиваемое отключение онлайн-функций
- Скрытие промо
- Удаление скачанных тем

YKeyboard Voice не связан ни с Яндексом, ни с Morphe. Каркас взят из Nyandex (GPL-3.0).

## Как пользоваться

Добавьте патчи в Morphe Manager как источник:

<a href="https://morphe.software/add-source?github=ElectroUndead/ykeyboard-voice">
  <img src=".github/assets/add-to-morphe.svg" alt="Добавить в Morphe" height="48">
</a>

- Не выключайте **Подменить подпись приложения**.
  Без него вход через Яндекс ID не работает.

### Поддерживаемые версии

| Приложение | Версии |
|---|---|
| Яндекс Клавиатура (`ru.yandex.androidkeyboard`) | `132.6`, `132.9`, `134.3` |

Проверялось только на этих версиях.

## Патчи

<!-- PATCHES_START EXPANDED -->
> **Патчей: 15** · Приложений: **1** (пересоберётся при релизе)

| # | Приложение | Патчи | Версия | Пакет |
|---|---|---|---|---|
| 1 | Яндекс Клавиатура | 15 | `132.6`, `132.9`, `134.3` | [`ru.yandex.androidkeyboard`](https://play.google.com/store/apps/details?id=ru.yandex.androidkeyboard) |
<!-- PATCHES_END -->

## Примечания

### Яндекс Клавиатура

- **Онлайн-функции**: при включении всех патчей клавиатура вообще не обращается к сети, так как приложение теряет разрешение на интернет.
- **Удаление тем**: позволяет удалить случайно скачанные темы.

## Сборка

Нужны JDK 17 или новее и Android SDK (`ANDROID_HOME`).

```bash
./gradlew :patches:buildAndroid
```

### Тесты

```bash
YK_APK=/path/to/keyboard/base.apk ./gradlew :patches:test --tests '*YandexKeyboardPatchApplyTest*' --rerun
```

## Лицензия

GPLv3, см. [LICENSE](LICENSE). Собрано на основе
[шаблона патчей Morphe](https://github.com/MorpheApp/morphe-patches-template); об ограничении на
использование названия Morphe см. [NOTICE](NOTICE). Патч «Подменить подпись приложения» использует
подмену подписи из библиотеки патчей Morphe.
