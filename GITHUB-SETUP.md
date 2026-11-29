# Публікація на GitHub і автоматичні оновлення

Репозиторій: `AnatoliiShashok/MediaToha` (якщо назва інша, зміни `REPO` у `Updater.kt`).

## Етап 1. Завантажити проєкт на GitHub
Найпростіше з Android Studio: **Git -> Create Git Repository** (вибери папку проєкту), потім **Git -> Manage Remotes -> +**: name `origin`, URL `https://github.com/AnatoliiShashok/MediaToha.git`. Далі **Git -> Commit** (усі файли, включно з `.github`) -> **Commit and Push**. Репозиторій має бути **Public**.

## Етап 2. Ключ підпису (робиться один раз)
Android оновлює додаток лише якщо APK підписаний тим самим ключем. Збережи ключ і паролі в безпечному місці (хмара + флешка). **Не додавай ключ у репозиторій.**
1. Створи ключ (`keytool` лежить у Android Studio: папка `jbr/bin`):
   `keytool -genkeypair -v -keystore mediatoha.jks -alias mediatoha -keyalg RSA -keysize 2048 -validity 36500`
2. Перетвори в текст: Windows PowerShell: `[Convert]::ToBase64String([IO.File]::ReadAllBytes("mediatoha.jks")) | Set-Clipboard`; Mac/Linux: `base64 -w0 mediatoha.jks`.
3. GitHub -> репозиторій -> **Settings -> Secrets and variables -> Actions -> New repository secret**. Додай 4 секрети:
   `KEYSTORE_BASE64` (текст з кроку 2), `KEYSTORE_PASSWORD`, `KEY_ALIAS` (mediatoha), `KEY_PASSWORD`.

## Етап 3. Випустити версію
1. Репозиторій -> **Releases -> Draft a new release**.
2. **Choose a tag** -> впиши `v5.2` -> **Create new tag on publish**. Назва релізу будь-яка.
3. **Publish release**.
4. Вкладка **Actions**: через 5-10 хвилин збірка закінчиться, а до релізу додасться `MediaToha-5.2.apk`.

## Як друзі отримують оновлення
- Перший раз вони ставлять `MediaToha-5.2.apk` з Releases (дозволити встановлення з невідомих джерел).
- Далі додаток сам перевіряє GitHub (раз на 6 годин і кнопкою «Перевірити оновлення» в Меню) і пропонує оновитись.
- Альтернатива без коду: додаток Obtainium з адресою репозиторію.

## Нова версія
Зміни код -> Commit і Push -> створи новий реліз з тегом `v5.3` (номер завжди більший). Версія береться з тегу автоматично.

## Важливо
- Перед першою установкою підписаного APK на своєму телефоні: «Меню -> Резервна копія -> Зберегти файл», потім видали стару (debug) версію й постав підписану, бо підписи різні. Потім відновись з файлу.
- Ліцензія GPL-3.0 (файл `LICENSE`), бо використовується NewPipe Extractor.
