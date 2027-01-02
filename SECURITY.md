# Security

## Which versions get fixes

Only the newest release. This is an alpha made by a very small team, so there is no guaranteed response time.

## Report a problem

Please do not put details of a security problem in a public issue.

1. Open the **Security and quality** tab of this project and choose **Report a vulnerability**.
2. Is that button not there? Open an issue that only says you found a security problem, without details, and ask for a private way to send them.

Useful to include: the app version (at the bottom of Settings), your Android version, and the steps to repeat it. Leave out your own tracks and position.

A fault that can mislead someone on the trail, such as a wrong position or a missed alert, matters just as much. That one can go in a normal issue.

## Check that your download is real

Only download from the [releases page](../../releases). Every release is signed with the same key, and Android refuses an update signed with another one. If that happens, do not remove the app to get round it: you would lose your treks, and the file may not be ours.

To check a file yourself, run `apksigner verify --print-certs <file>.apk`. The SHA-256 digest of the certificate must be:

    e8d3c777ccf920ea5650e5b573d43e01bce11f208c926a59390d943536fe7bfa

## How the app protects you

- It has no account and no server of its own, so there is no central place with your data.
- All connections it makes use HTTPS.
- Routes, treks and settings are in the app's private storage.
- Restoring a back-up only accepts file names the app makes itself, never replaces what you have, and stops at 1 GB.
- A downloaded map only counts once it unpacks without errors and really opens.
- It has no web view and runs no code from the internet.

## Known limits

- Maps, trail data and relief are not signed by their makers. The app relies on HTTPS and checks for damage, but cannot prove who made the file.
- There is no limit on the size of a GPX file. A huge one can make the app stop, so only open files you trust.
- Back-up files and your what3words key are not encrypted by the app.
- The app does not check for new versions. Look at the releases page now and then.
- Nobody outside the project has reviewed its security.
