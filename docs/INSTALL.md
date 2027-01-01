# Installing Raah

You need a computer, a USB stick, and the private file `raah-signing-secrets.txt`.

## Step 1: give GitHub the signing key (once only)

An Android app is "signed" with a key. An update installs over the old version only if the key is the same. The key is a secret, so it is not in this repository.

1. Open <https://github.com/moizb98/Raah/settings/secrets/actions>.
2. Click **New repository secret**. Name: `RAAH_KEYSTORE_PASSWORD`. In the big box, paste the password from the file. Click **Add secret**.
3. Click **New repository secret** again. Name: `RAAH_KEYSTORE_BASE64`. Paste the one very long line from the file, all of it. Click **Add secret**.

**Back up the key.** Keep two copies of `raah-signing-secrets.txt`: one in your password manager or private cloud drive, and one on a USB stick at home. Never upload it to GitHub. If it is lost, you would have to uninstall Raah, and lose its settings, before installing a new version.

## Step 2: download the APK

1. Open <https://github.com/moizb98/Raah/actions/workflows/build.yml> while signed in to GitHub.
2. Click the newest run. If it failed only because the key was missing, click **Re-run jobs**, then **Re-run failed jobs**, and wait about 5 minutes.
3. At the bottom, under **Artifacts**, click **raah-apk**. A zip file downloads.
4. Unzip it. Inside is `raah.apk`.

## Step 3: install it in the car (parked)

1. Copy `raah.apk` onto the USB stick. If the unit cannot read the stick, format the stick as FAT32 and copy it again. **Formatting erases everything on the stick.**
2. Plug the stick into the head unit and open its file manager app.
3. Open the USB stick and tap `raah.apk`.
4. If Android says installing unknown apps is not allowed, tap **Settings**, allow it for the file manager, and go back.
5. Tap **Install**, then **Open**.

Raah then guides you through its setup. Afterwards follow [CHECKLIST-RAAH.md](CHECKLIST-RAAH.md).

Raah Test is no longer needed. If it is still your home screen, open its card 2 and tap **3. Put the unit's own home back**, then uninstall it.

## Removing it

Settings > Apps > Raah > Uninstall. The unit's own home screen comes back by itself.
