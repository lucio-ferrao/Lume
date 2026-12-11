# Lume
An opinionated home keyboard for Android: a fork of [HeliBoard](https://github.com/HeliBorg/HeliBoard) that is also the home screen and the screen off.

A personal project for one phone (a Pixel 8 Pro) and Portuguese (Portugal), formerly Keyarchy and Homekey. Debug APKs are in the [releases](https://github.com/lucio-ferrao/Lume/releases). The internet permission is only for Mousarchy (the phone's own wireless debugging); dictation uses the system speech recognizer.

# Launcher and home screen
The icon at the left of the suggestion strip turns it into a search; chosen as home app, Lume shows the same list above a search field, with the keyboard always open.

- Apps of every profile (main, work, private space), with names and tags (also imported from [KISS](https://kisslauncher.com/)), ordered by recent use
- People: starred contacts open their chat in WhatsApp, Element X or MatriX; other contacts by search; their messages and birthdays under their names
- Notifications, a navigation going on, what players play, today's events, and whole-day events and birthdays at fixed places for today, tomorrow and the day after
- App shortcuts, and the sessions of [Termarchy](https://github.com/lucio-ferrao/Termarchy) by their agent: green when finished, red when it asks
- Web addresses, phone numbers, timers and alarms, Settings screens, `ssh` and port forwards through Termarchy, web search with `s`
- Dictation and spoken commands (open an app, call someone, send a message)
- Swipe an entry aside to dismiss it; long press for its name, tags and actions
- Notifications with the screen off: a black always-on display with a clock, the Lume icon on the fingerprint sensor and the notification icons around it

# Keyboard
HeliBoard's features, with:

- A Portuguese (Portugal) dictionary without Brazilian spellings, accent misspellings corrected
- Emojis in the suggestion strip, searched by name, also after `:`
- No toolbar, nothing on the space bar, Ctrl by sliding from shift, backspace held deletes words
- The last screenshot offered to paste; notifications shown while typing
- Terminal fields of Termarchy: prose for a coding agent, commands and files for a shell
- Bluetooth devices cannot start music by themselves

# Learning
- A suggestion picked for a typo, or an autocorrection corrected soon after, is remembered at once; an autocorrection undone counts only the second time
- Completing a word is not a correction; letters alone and misspellings the dictionary corrects are not learned
- A long press on a suggestion: don't suggest it, don't correct to it, or forget it; everything learned is listed in Settings › Text correction › Learned words

# With the PC
[Mousarchy](https://github.com/lucio-ferrao/Mousarchy) brings the PC's mouse and keyboard to the phone across the edge of the screen; Lume runs its server (Settings › Mousarchy).

# Setup
- Choose Lume as keyboard and as home app
- Notification access, the accessibility service "Lume chats", and the permissions for contacts, calendar, microphone and photos
- For glide typing, HeliBoard's closed source library; for Mousarchy, pairing with wireless debugging

# Building
`./gradlew assembleDebug` gives `app/build/outputs/apk/debug/Keyarchy_<version>-debug.apk` (package `org.ferrao.homekey.debug`).

# License
GPL v3.0, like HeliBoard ([LICENSE](/LICENSE)); the AOSP Keyboard code is under [Apache 2.0](LICENSE-Apache-2.0). The dictionary comes from the [pt_PT word list](https://codeberg.org/Helium314/aosp-dictionaries) of the [Leipzig Corpora Collection](https://wortschatz.uni-leipzig.de/en/download/) (CC BY 4.0), the emoji names from [CLDR](https://cldr.unicode.org/) (Unicode License v3). The icon, a crown of three `^` over the `_` of the cursor, is Lume's own.

# Credits
[HeliBoard](https://github.com/HeliBorg/HeliBoard) and its [contributors](https://github.com/HeliBorg/HeliBoard/graphs/contributors), [OpenBoard](https://github.com/openboard-team/openboard), [AOSP Keyboard](https://android.googlesource.com/platform/packages/inputmethods/LatinIME/), [LineageOS](https://review.lineageos.org/admin/repos/LineageOS/android_packages_inputmethods_LatinIME), [Simple Keyboard](https://github.com/rkkr/simple-keyboard), [Indic Keyboard](https://gitlab.com/indicproject/indic-keyboard), [FlorisBoard](https://github.com/florisboard/florisboard/).
