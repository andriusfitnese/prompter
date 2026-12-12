# Release signing key

GitHub Actions signs every APK with your own release key. You make the key once, on your
PC, and store it as two GitHub secrets. It never goes into the repository.

Keep the key safe and back it up. Android only installs an update over an existing
install when it is signed with the same key. If you lose the key, you'll have to
uninstall the app (and lose its saved scripts) before installing a build signed with a
new key.

You don't need a JDK or Android Studio for this. Git for Windows comes with `openssl`,
which can make the key.

## 1. Make the key (PowerShell)

Run these in PowerShell from any folder outside the repository, for example your
Documents folder. Pick a long password and put it in your password manager first. You'll
type it at the prompts.

```powershell
cd $HOME\Documents
```

```powershell
& "C:\Program Files\Git\usr\bin\openssl.exe" req -x509 -newkey rsa:4096 -sha256 -days 10000 -nodes -keyout prompter-release.key -out prompter-release.crt -subj "/CN=Prompter"
```

```powershell
& "C:\Program Files\Git\usr\bin\openssl.exe" pkcs12 -export -name prompter -inkey prompter-release.key -in prompter-release.crt -out prompter-release.p12
```

The second command asks for an export password twice. That's the key's password.

Then delete the unprotected private key file. The `.p12` file holds everything:

```powershell
Remove-Item prompter-release.key, prompter-release.crt
```

Back up `prompter-release.p12` and the password somewhere safe, such as your password
manager's file attachments or an encrypted drive.

## 2. Add it to GitHub as secrets

From the repository folder (`gh` must be logged in):

```powershell
cd $HOME\projects\prompter
```

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("$HOME\Documents\prompter-release.p12")) | gh secret set ANDROID_KEYSTORE_BASE64
```

```powershell
gh secret set ANDROID_KEYSTORE_PASSWORD
```

The last command asks for the password and doesn't show it on screen.

Check that both secrets are there (only their names are shown):

```powershell
gh secret list
```

## 3. Build

Push to `main`, or start a build by hand:

```powershell
gh workflow run android.yml
```

The build log shows the signing certificate's fingerprint under "Check the signature".
It stays the same for every build, as long as the key is the same.

## What the workflow does with it

`.github/workflows/android.yml` decodes `ANDROID_KEYSTORE_BASE64` into a temporary file on
the build machine, which is thrown away after the build. It passes the file's path and
the password to Gradle through environment variables (`PROMPTER_KEYSTORE`,
`PROMPTER_KEYSTORE_PASSWORD`, `PROMPTER_KEY_ALIAS=prompter`). `android/app/build.gradle.kts`
reads them. If the secrets are missing, the workflow still compiles and tests everything,
but it publishes no APK and fails with a note pointing here.
