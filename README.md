# GlassTV

![GlassTV: your TV, in the colors of what you watch](docs/images/banner.jpg)

https://github.com/user-attachments/assets/16c6bf29-a65c-4ecc-8f97-b1af6207b3a6

GlassTV is a home screen for Google TV and Android TV. The page takes its colors
from whatever you're on, with the show's picture melting into it, and your apps
sit in a dock made of glass.

You can download the latest APK from the
[releases page](https://github.com/theglassmaker/GlassTV-for-Android/releases/latest).
GlassTV looks there for updates itself, so you only need to put it on the TV by
hand once. [Installing it](#installing-it) has the steps.

It's from the same place as
[GlassCast](https://github.com/theglassmaker/GlassCast-for-Android), a podcast
app, and [GlassBook](https://github.com/theglassmaker/GlassBook-for-Android), an
audiobook player. It's free, and there are no ads.

## What it does

Your favorite apps are in the dock, with what's on in each one above it. Under
that is Continue Watching, then your music and podcasts, and then every other
app, in the order you put them. The rows themselves can be moved too, above the
dock if you like, or left out: that's in Settings, under Home Screen. What the
remote is on gets a little bigger, with the least of a glow in its own color.

Hold OK on anything to see what you can do with it: move it, put it on the dock
or in a folder, rename it, give it another picture, or hide it. What you move
makes room for itself as you go.

When you leave an app, you're back where you opened it from. Press Home once more
for the top of the page.

![Holding OK on an app, and Control Center](docs/images/menus.jpg)

Hold Home, or press the switches in the corner, for Control Center. It has what's
playing, light and dark, a sleep timer, the screensaver, and the way into the
TV's own settings.

It works in every other app too, without leaving it. Hold Home there and Control
Center comes up over the app, with the time and the weather, while what you're
watching goes on underneath. If you'd rather have it on another button as well,
like the star on Google TV's remotes, choose one in Settings, under This TV.

The star next to the clock opens Gemini, or Google Assistant on a TV that doesn't
have Gemini yet.

The magnifying glass is search. It looks through your apps, the shows in them,
and your music and podcasts while you type. For whatever isn't there, it opens
Gemini, so you can ask out loud, or an app that has a search of its own, with your
words already in it.

![Search, and the screensaver](docs/images/search.jpg)

Leave the remote alone for five minutes, or however long you like, and the
screensaver starts. It can be the sky outside, pictures, what's on in your apps,
the pictures on your TV, or only a clock on black. How big the clock is, where it
sits, what else is on it, how dim it all is and when the TV turns off after that
are in Settings, under Screensaver.

There are three looks. In Material Glass the pages are flat and full of color,
and only what floats is glass. You can have it frosted, or liquid, which is
clearer. Original is the plain one, and Sea Glass has paler pages and titles set
in a serif. All three have light and dark, or can follow the sun.

![The three looks](docs/images/looks.jpg)

Moving around makes a sound, a short, soft tap that's a little deeper on big
things and lighter on small ones. Opening something, going back and flipping a
switch have their own. There are three kinds to choose from, in Settings under
Sounds: Droplet, Pebble, which is small and dry, and Velvet, which is deep and
soft. You hear each one as you choose it, and they can be louder, softer or off.

### The weather, behind everything

Turn on Live Weather in Control Center and the sky behind your apps is the one
outside your window. Clouds go by, rain and snow fall, there's lightning in a
storm, and the sun comes up and goes down when it really does. It can be drawn or
realistic, and you can also pick one kind of weather and keep it.

![Six kinds of weather behind the home screen](docs/images/weather.jpg)

You can put a picture there instead. There are seventeen to choose from, a new
one every day from Bing if you'd like that, or one of your own.

![All Apps, Settings, and Continue Watching](docs/images/apps.jpg)

## Installing it

GlassTV isn't in a store. Download the APK from the
[releases page](https://github.com/theglassmaker/GlassTV-for-Android/releases/latest)
and get it onto the TV whichever way you like: with any app that sends files to a
TV, or from a computer with adb.

For adb, turn on developer options first. In the TV's settings, open System and
then About, and press OK on Android TV OS build seven times. Now there's Wireless
debugging, under System and Developer options. Its Pair device with pairing code
shows the address and the code that the first command wants. The second one takes
the address on the Wireless debugging page itself, which ends in a different
number.

```
adb pair <the pairing address>
adb connect <the TV's address>
adb install -r GlassTV.apk
```

An older TV may only have USB debugging there. Turn that on, leave out the
pairing, and connect to the TV's address with `:5555` after it.

One more command is worth running after installing it. It has Android compile all
of GlassTV right away, where it would otherwise get around to it over the next day
or so:

```
adb shell cmd package compile -m speed -f com.glasstv.launcher
```

After that, GlassTV keeps itself up to date. It looks at the releases page twice
a day at most and says when there's something newer. Nothing is downloaded until
you press Update, and what comes in is checked against the sum that GitHub gives
for it. Android asks once whether GlassTV may install it. The switch for all of
that is in Settings, under About.

It needs Android 8.0 or newer, and a graphics chip that knows OpenGL ES 3.0,
which every TV with Google TV has.

## Setting it up

The first time it opens, GlassTV walks through these one at a time. Every one of
them can be left for later, in Settings under This TV.

**The Home button.** Google TV has no setting for choosing a home screen, so
GlassTV listens for the Home button instead, with an accessibility service. Turn
on GlassTV Home Button in the TV's settings, under System and Accessibility. It's
also what lets Control Center open over other apps. It only looks at the Home
button, at another one if you choose one for Control Center, and at which app's
window opens. It can't read anything on the screen.

Android holds that switch back for apps that were installed from a file. If it
won't turn on, run this once and try again:

```
adb shell appops set com.glasstv.launcher ACCESS_RESTRICTED_SETTINGS allow
```

On a TV that does let you choose a home screen, choose GlassTV. Then this is only
needed for Control Center over other apps.

**What's playing.** With notification access, Control Center can play and pause
whatever is on, and GlassTV can remember where you were in it. Notifications
themselves are never read. Some TVs hide that page, and then this does it:

```
adb shell cmd notification allow_listener com.glasstv.launcher/com.glasstv.launcher.MediaListenerService
```

**Your shows.** Some apps share what's on in them with the TV's home screen.
Android asks once whether GlassTV may see it.

**Opening by itself.** With the Home button set up, GlassTV opens when the TV
starts. It can open each time the TV wakes up too. Both are in Settings, under
This TV.

**The screensaver, in every app.** On GlassTV's own screen it starts by itself. To
have it start over other apps as well, run this once, and then turn on In Every
App in Settings, under Screensaver:

```
adb shell pm grant com.glasstv.launcher android.permission.WRITE_SECURE_SETTINGS
```

Turning it off again puts back the screensaver the TV had before.

## Where Continue Watching comes from

From two places, put together with the newest first.

Some apps share it with the TV. GlassTV shows that as it is, and picking
something takes you right to it.

Most don't, because Google TV keeps its own list on Google's servers. But every
app that plays video tells Android what's playing, which is how the remote's
play button works. With notification access, GlassTV keeps a short list of that:
the title, the picture and how far in you were. Picking one goes back to the
app, at the same second if it's still open in the background. Music and podcasts
get a row of their own.

The list stays on the TV. You can switch it off, clear it, or leave single apps
out of it, in Settings under Shows.

## If it's slow

GlassTV draws the whole screen itself, on a thread of its own, and nothing at all
when nothing is moving. It starts at 1080p. If it finds the TV can't keep up, it
draws a little softer by itself, and you can choose that yourself in Settings,
under This TV and Drawing. Show How Fast It's Drawing puts the numbers in the
corner.

If Live Weather is too much for your TV, Less Motion in Settings holds it still.

## Backing it up

Back Up Now, in Settings under This TV, saves your setup as one picture in the
TV's Pictures folder: the dock, folders, rows, names, pictures and settings. You
can look at it, and Restore a Backup reads it back. Copy it as a file, because
apps that compress photos lose what's inside.

## What it talks to

The weather is asked from [Open-Meteo](https://open-meteo.com), which is told a
rough place and nothing else. Unless you've picked a city, that place is worked
out from the TV's internet address by [ipwho.is](https://ipwho.is), about once a
day. Bing is only asked for its picture of the day if you've chosen that, and
shows' pictures come from the apps' own servers. With the weather off everywhere,
GlassTV asks neither of the first two for anything. GitHub is asked whether
there's a newer GlassTV, unless you've switched that off.

What you look for in Search stays on the TV until you send it on yourself.
There's no account, and nothing is sent to me.

## If it stops working

The next time GlassTV opens, it says what went wrong. A photo of that is all I
need. You can send it to me on X, [@thegIassmaker](https://x.com/thegIassmaker),
or put it in an issue here.

## Building it

Open the folder in Android Studio, choose **release** under Build Variants, and
build an APK. Don't judge how smooth it is by a debug build.

It comes out signed with your own debug key. Android only lets an app be replaced
by one with the same key, so what you build doesn't go over the one from the
releases page, or the other way around. Uninstall one before you install the
other. A backup from Settings carries your setup across.

There's no Compose in it, and there are no views to speak of. `gl` is what talks
to the graphics chip, `look` has the colors, type and glyphs, `sky` is the
weather, `stage` is everything you see, and `data` is everything it knows.

## Support

If you'd like to support it, you can
[buy me a coffee](https://buymeacoffee.com/theglassmaker).

## License

GlassTV is free software under the GNU General Public License v3.0, like
GlassCast. You can use it, change it and share it, as long as what you share
stays under the same license with its source available. The full text is in
[LICENSE](LICENSE).

## Credits

GlassTV is set in [Google Sans](https://github.com/googlefonts/googlesans) by
Google, and the Sea Glass look in
[Figtree](https://github.com/erikdkennedy/figtree) by Erik Kennedy and
[Newsreader](https://github.com/productiontype/Newsreader) by Production Type,
all under the SIL Open Font License (see GOOGLE-SANS-OFL.txt, FIGTREE-OFL.txt and
NEWSREADER-OFL.txt). Google Sans is a trademark of Google; GlassTV isn't
affiliated with Google.

The Material Glass look started from [Rikin Marfatia](https://x.com/heyrikin)'s
[Material Glass](https://github.com/Rahkeen/MaterialGlass), his blend of
Material 3 Expressive and glass. GlassTV has its own code for it.

Most of its symbols are
[Material Symbols](https://github.com/google/material-design-icons) by Google,
under the Apache License 2.0 (see MATERIAL-SYMBOLS-LICENSE.txt).

Its sounds are made from the
[Material Design product sounds](https://web.archive.org/web/20190717142129/https://material.io/design/sound/sound-resources.html)
by Google, changed for GlassTV, under
[CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) (see
MATERIAL-SOUNDS-LICENSE.txt).

The way its glass bends what's behind it started from
[Liquid-Glass-Android](https://github.com/QWEA0/Liquid-Glass-Android), under the
MIT License (see LIQUID-GLASS-ANDROID-LICENSE.txt), and Sea Glass from the
[Sea Glass](https://github.com/mttmcknn/sea-glass) library for Compose, under the
Apache License 2.0 (see SEA-GLASS-LICENSE.txt).

The weather is from [Open-Meteo](https://open-meteo.com), whose data is offered
under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). Its list of
cities is based on [GeoNames](https://www.geonames.org).
