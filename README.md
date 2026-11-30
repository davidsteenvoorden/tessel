# Tessel

A landscape twin-stick shooter for Android. Left thumb moves, right thumb aims and fires. Geometric enemies pour in from the edges, break into pieces when you hit them hard enough, and drop coins you spend between stages. Every fifth stage ends in a boss. Up to eight friends can play on one team, each on their own phone, with no internet and no account.

![A stage in progress](docs/stage.png)

## How a run goes

Each stage lasts a minute. When it ends you get a few seconds to pick up what is left, then the shop opens. Coins still on the floor then are gone. You can buy the same upgrade as many times as your coins allow, but every level costs more than the one before, and everything costs more the further you get, because coins are worth more too. Besides damage, fire rate, multishot, speed and the rest, there are Critical Hit (a chance of double damage), Regeneration (a pip back every so often), Knockback and Dodge (a chance a hit misses), so there is still something to buy deep into a run.

New kinds of enemy keep turning up as the stages go by: ones that keep their distance and shoot, ones that aim a line and charge down it, ones that split in two or in four, turrets that park and spin. Each kind has its own colour and shape. Enemy shots are always hollow orange rings, and anything that is about to fire or charge warns you first.

Stage 50 is the last one, and it ends in the Core. In its first form it lights up squares of the floor in a checkerboard, first with red stripes as a warning and then solid for the hit, which costs health and stuns you for a moment, and it takes one perk from each player. The longer the fight lasts, and the less health it has, the faster it works. When it falls it comes back smaller, with the eight bosses of the game in bubbles round it on chains: it sends three out at a time, flies hurt ones back to be mended, and keeps taking perks. Beat the Core and all eight to complete the run; your perks come back when the Core falls. The run ends there, marked Completed, or Failed if you go down.

From stage 6 some enemies are elites, wearing a gold ring: armored ones take half damage, fast ones run at you, splitting ones leave Pips behind and bursting ones fire a ring when they break. They have more health and pay more coins and score, and now and then one drops a surge, a few seconds of faster and harder shots. After each boss you choose one of three perks, such as Second Wind, Siphon or Shockwave, which last the rest of the run. From stage 4 the shop sometimes sells a rare upgrade: three levels in one buy at a higher price.

Bosses cannot be hurt while they walk in, only once they start attacking.

Stage 5 brings the first boss, and another follows every five stages. There are eight, each with its own way of attacking, and after the eighth the line starts over with tougher versions.

Pausing shows the run so far beside the menu: kills, damage, shots, coins, hits taken and upgrades. In a team it is a table with a column per player, and whoever leads a row that is worth winning stands out. The same numbers come up when the run ends.

A clock beside the pause button shows how long the run has lasted, and your score sits next to it. The score counts time alive, stages cleared, bosses beaten, upgrades bought, revives and kills, with bigger enemies worth more, and the difficulty multiplies the lot: Easy by 0.6, Normal by 1, Hard by 1.5 and Impossible by 2.2. When you go down, the last screen shows the enemy that did it, the score and where it came from, and the run in numbers.

Long runs do not have to be played in one go. Pause and pick Save and Quit, and the run waits for you at the shop before the stage you were on. A run also saves itself at every shop, so closing the app or a flat battery costs at most one stage. Play shows your saved runs (up to five) beside New Run; a run you finish or leave is not kept.

New players are offered a short tutorial the first time the game opens, and it can be run again from How to Play in Settings. It walks through moving, aiming and firing, and then dodging enemy shots, in an arena where nothing hurts. A Skip button is always on screen, and nothing from the tutorial counts toward your statistics.

Settings has Break Reminders, off by default and adjustable from 20 to 90 minutes. When the time is up the game pauses behind a card that offers Save and Quit or Keep Playing. In a team the reminder pauses everyone, and whoever answers answers for all of them. Time away from the game for five minutes counts as a break.

The Statistics page on the home screen has four tabs: an overview with your best score on each difficulty and your totals, a list of past runs, a logbook of every enemy and boss, and achievements. Enemies show as a grey outline until you meet them; after that the logbook counts how many you have beaten and how often each one has beaten you.

Achievements are cards in four tiers, Easy to Legendary, each with a progress bar. Counters step up, so killing 500 enemies is an Easy one and 100,000 is Legendary, and there are goals for bosses, depth, difficulties, time played, revives, co-op and duels. They are worked out from your saved history, so runs you already played count. Difficulty is chosen in the Play dialog and nowhere else; Play Together uses the same setting.

There are four difficulties. Easy is for your first runs: slower and softer enemies, slower shots, ten health where Normal gives eight, more coins, and bosses with less than half their usual health. Normal is a fair fight. Hard and Impossible take all of that the other way.

![The Gyre, the boss at stage 20](docs/boss.png)

## Playing together

One phone taps Host and gets a four-letter code. The others tap Join and pick that code from the list. If your phones have NFC, the host can simply hold each friend's phone back to back with theirs and it joins on its own (Tessel has to be open on the friend's phone).

The phones find each other and pair using Google's Nearby Connections, so they need Google Play services, and Bluetooth and Wi-Fi switched on. Wi-Fi does not have to be connected to a network. More players means more enemies, and bosses with more health. Standing players are solid, so you can shove a teammate. The host can also tick Duel in the lobby: no enemies, shots hurt other players, and the last one standing takes the round. Shots from two players that meet cancel each other out, unless one still has pierce left; that only happens in a duel. The host picks how many rounds to win, how much health everyone has and a budget of loadout points. Each player spends those points on their own upgrades in Customize, one point per level. A duel is never saved and does not count as a run, only toward the duel achievements.

In the lobby everyone has a character card with Customize and Ready. Customize picks one of five shapes and a fill and outline color, so it is clear who is who; a combination someone else already has is dimmed. The host sees who is ready or still customizing and can start whenever they like. Looks are swapped once in the lobby as a few bytes each and drawn by every phone itself, so they add nothing to the game's traffic. Each phone remembers its look for next time. Playing alone keeps the usual look. Coins are shared out evenly: whoever walks into one, everyone in the team gets the same amount.

Once a game starts, if the phones are on the same Wi-Fi network (at home, or one phone's hotspot), they stop going through Nearby and talk straight to each other over that network. That is several times quicker, because Nearby adds its own delay to every message. If the phones share no Wi-Fi network, for example outside, the host's phone makes a small Wi-Fi Direct group of its own and the other phones join it without any dialog, then talk straight to each other over that. This needs Android 10 or later on every phone; older phones stay on Nearby. If the direct link drops, they carry on through Nearby and try the direct link again a few seconds later. Nothing leaves your network.

Each phone decides for itself what its own shots hit and what hits it, judged against exactly what it shows. The host goes along with that, so on a slow link you never lose a shot you landed or take a hit you dodged. Enemies you finish break the moment your shot lands, and coins you walk into are yours at once, without waiting for the host.

In a co-op game the top right corner shows how the phones are linked and the round trip between them, for example "Direct 12 ms". Direct means the phones talk straight over your Wi-Fi network; Wi-Fi, Bluetooth and Bluetooth LE mean the game goes through Nearby on that radio. Green is quick, amber is noticeable and red is slow; Bluetooth LE is always red, because it cannot keep up. If you do not see Direct, give it a few seconds: the phones may be setting up their own Wi-Fi Direct group. Settings can hide the readout.

If a phone drops out, the game waits 20 seconds for it to come back. The host can also choose to play on without it.

To stop and carry on another day, anyone can pick Multiplayer Pause in the pause menu. The game is saved on the host's phone and everyone goes back to the menu. Next time the host opens Play Together, taps Continue, and the others join the usual way; each phone gets its own seat back. The run picks up in the shop before the stage you were on, with what everyone had then. The host's phone keeps that save after every shop anyway, so a flat battery does not cost you the run either. A run that ends, or that the host leaves on purpose, is not kept.

## Controllers

A Bluetooth or USB controller works alongside the touch sticks. The left stick moves, the right stick aims and fires, the right trigger fires wherever you last aimed, and Start pauses. In the menus the d-pad moves a ring from button to button and A presses it.

![Four players on one team, in the light appearance](docs/team.png)

![The shop between stages](docs/shop.png)

## Install

Download the newest `tesselvX.Y.apk` from the [releases page](../../releases) and open it on your phone. Android will ask you to allow installs from your browser or file manager the first time. Tessel needs Android 8 or newer.

From version 0.3 on, Settings has an Updates section at the bottom. Check for Updates looks at this page and installs a newer version if there is one. That is the only time Tessel uses the internet. In co-op the phones also talk to each other over your local network, but never past it.

All phones in a game need the same version.

## Building it yourself

You need a JDK (17 or newer) and the Android SDK with platform 37.

```
./gradlew assembleDebug        # app/build/outputs/apk/debug, installs next to a release as "Tessel Dev"
./gradlew test                 # the game logic runs on the JVM, no phone needed
./gradlew distApk              # signed release in dist/, needs a keystore.properties
./gradlew shots                # redraws the pictures in docs/ with the game's own renderer
```

`keystore.properties` sits in the project root and is not part of the repo. It holds `storeFile`, `storePassword`, `keyAlias` and `keyPassword`. Without it, release builds are signed with the debug key.

## Known limits

Co-op has been played on two phones (a Galaxy A71 and an A13), and the in-app updater has updated both. Games with more than two phones, saving a game, the break reminder in a team, the statistics page, the NFC tap and controllers have been tested in code but not yet on real hardware. Sound is short synthesised effects made in code, and can be switched off in Settings. The pictures above were drawn on a computer by the game's own rendering code at the A71's resolution, not captured from a phone.

## Credits

Tessel is a personal project by David Steenvoorden, built together with Claude Code. Every enemy, boss, shape and icon is original and drawn in code. It uses Android, Jetpack Compose (Apache License 2.0) and Google's Nearby Connections.

The code is released under the [MIT License](LICENSE).

