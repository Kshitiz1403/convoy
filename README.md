# Convoy

A small Android app for riding in a group of 2–3 friends:

- **Call a halt** that cuts through: alarm tone, vibration, and a spoken message
  ("Halt! Rahul needs fuel. 800 meters behind you."), played through a Bluetooth helmet headset if one
  is connected. The caller hears "Amit got it" as each friend's phone receives it.
- **Live locations** of everyone on a map, with speed, distance, "stopped 4 min", "no signal" and battery.
- **Shared destination and regroup point**: one person sets it, everyone gets an alert and a
  **Go** button that opens Google Maps navigation (two-wheeler mode).
- **Stops on the way**: plan them before you leave or add them as you ride. Convoy says who's still missing at
  each one and leads you on to the next.
- **Arrival times**: how long you still need, and when each friend gets there.
- **Speed dial**: call a friend with two taps, without leaving for the phone app.
- **Hold to talk**: say something and it plays in everyone's helmet, also out of intercom range.
- **An SOS that reaches everyone**: friends who aren't riding too, with Convoy closed, and your family by text. It opens a card
  with 112, where you are, and what a doctor would ask.
- **Family can follow along** on a web page, without Convoy: just this ride, or every ride of the group.
- **Your year in rides**, as a picture to share.
- **Bike care**: reminds you of the chain, the service, insurance and PUC in time.
- **Automatic alerts**: a friend has been stopped for 3+ minutes while you're riding (breakdown? fall?),
  or a friend who was near you is now 2+ km away.

Ways to call a halt without fiddling with your phone:
- a floating red **HALT bubble** over Google Maps (press and hold it),
- the **Halt** button in the ride notification,
- your helmet **intercom**'s play button: pause, then play (opt-in),
- the big button in the app, plus Fuel / Break / Issue / SOS.

Follows the phone's light/dark setting, map included.

| Riding | A friend calls a halt | At night | Settings | Joining |
|---|---|---|---|---|
| <img src="docs/screenshots/riding.png" width="160"> | <img src="docs/screenshots/halt.png" width="160"> | <img src="docs/screenshots/dark.png" width="160"> | <img src="docs/screenshots/settings.png" width="160"> | <img src="docs/screenshots/join.png" width="160"> |

<sub>The real app on a virtual phone, with made-up friends.</sub>

## 1. One-time Firebase setup (about 5 minutes)

Firebase is Google's free backend. It relays positions and halts between phones.
Its free "Spark" plan is far more than 3 riders need. Ride invites (step 5, optional) need the
pay-as-you-go "Blaze" plan, which stays free at this scale.

1. Go to <https://console.firebase.google.com>, click **Create a project**, name it e.g. `convoy`,
   and turn Google Analytics **off**.
2. **Build → Authentication → Get started → Sign-in method → Anonymous → Enable → Save.**
3. **Build → Realtime Database → Create database.** Pick the location closest to you
   (e.g. Singapore for South Asia), choose **Start in locked mode**, then **Enable**.
   Open the **Rules** tab, replace everything with the contents of [`database.rules.json`](database.rules.json),
   and click **Publish**.
4. Click the gear icon → **Project settings** → under *Your apps* click the **Android** icon.
   Package name: `app.convoy`. Click **Register app**, then **Download google-services.json**
   and save it as `app\google-services.json` in this folder. Skip the remaining wizard steps.

   Do step 3 before step 4: the file has to include the database URL.
5. **Ride invites, and SOS for friends who aren't riding (optional).** When someone taps Start ride, everyone else gets
   "*Asha started a ride*" with a **Join** button, even with Convoy closed. An SOS reaches them the same way. That needs two
   small server functions ([`functions/index.js`](functions/index.js)), which need the Blaze plan:
   - In the Firebase console, **Upgrade** the project to **Blaze** and set a budget alert (e.g. $1).
     Cloud Functions' free tier is 2 million calls a month; a ride start or a halt is one call, and the
     notifications themselves (Firebase Cloud Messaging) are free.
   - Install [Node.js](https://nodejs.org) and the Firebase CLI (`npm install -g firebase-tools`),
     run `firebase login`, then from this folder:
     ```
     cd functions && npm install && cd ..
     firebase deploy --only database,functions --project <your-project-id>
     ```
     This also publishes `database.rules.json`, so you don't need to paste it in again later.
   - The first deploy can say "*first time using 2nd gen functions… retry in a few minutes*": wait and
     run it again. If it fails with "*billing account … disabled in state absent*", Google hasn't
     accepted the billing account for Cloud Storage yet; Google Cloud billing support can fix that.

   Without this step everything else works; friends just start their rides themselves, and an SOS only reaches phones with a
   ride running (and the people you have it texted to).
6. **Group links (optional).** Share sends a link like `https://<project-id>.web.app/join/K7QX2M`.
   Tapping it opens Convoy with the code filled in. On a phone without Convoy, the link is a page with the
   code and a download button. The page is in [`hosting/`](hosting) and is free on Firebase Hosting:
   - Set `joinHost` in `app/build.gradle.kts` to your project's `<project-id>.web.app`, and the database address at the top of
     the script in `hosting/live.html` (the page family follows a ride on) to yours.
   - Put your signing key's **SHA-256** in `hosting/.well-known/assetlinks.json`, so Android opens the
     links straight in Convoy. Get it from a built APK with
     `apksigner verify --print-certs Convoy.apk` (in the Android SDK's `build-tools`), written with colons.
   - `firebase deploy --only hosting --project <your-project-id>`

## 2. Google Maps key (optional, about 5 minutes)

With an API key in the build, the map is Google Maps, place search uses Google Places, dropped pins are
named by Google and arrival times include traffic. Without one, the map is OpenFreeMap, and search, pin names
and (rough) arrival times use OpenStreetMap (all free, no key).

**Cost:** showing a Google map with markers is free and unlimited
([pricing](https://developers.google.com/maps/documentation/android-sdk/usage-and-billing)), but Google
requires a billing account (a card on file) before the key works. Place search is free up to 10,000
type-ahead requests and 10,000 picked places a month
([pricing](https://developers.google.com/maps/billing-and-pricing/pricing)); a handful of riders won't get
near that. Convoy only fetches a picked place's coordinates (the cheapest tier), never its details. Naming
a dropped pin (Geocoding) is free up to 10,000 a month too. Arrival times (Routes) are billed per rider asked
about, and per stretch between two stops. Two-wheeler times are the dearest tier: free up to 7,000 a month if
Google bills you in India ([pricing](https://developers.google.com/maps/billing-and-pricing/pricing-india)), but
only 1,000 elsewhere.

**The key is inside the APK**, so anyone with the APK can extract it. The restrictions below limit what a
copied key can do, and the daily caps in step 5 limit what it can cost.

Put the key in a **separate Google Cloud project**. Turning on billing for your Firebase project would move
Firebase from the free Spark plan to pay-as-you-go Blaze.

1. Go to <https://console.cloud.google.com>, create a project (e.g. `convoy-maps`) and link a billing account.
2. **APIs & Services → Library**: enable **Maps SDK for Android**, **Places API (New)**, **Geocoding API** and
   **Routes API**.
3. **APIs & Services → Credentials → Create credentials → API key**, then edit the key:
   - *Application restrictions*: **Android apps** → add package `app.convoy` with this SHA-1 fingerprint
     (this computer's signing key):
     `25:B2:E1:43:3F:EF:7A:E0:02:16:32:4C:5B:FB:EA:2A:E3:51:A9:A9`
   - *API restrictions*: **Restrict key** → only **Maps SDK for Android**, **Places API (New)**,
     **Geocoding API** and **Routes API**.
4. **Billing → Budgets & alerts**: create a budget of e.g. $1 so you get an email if anything is ever charged.
   A budget only warns; it doesn't stop charges. Step 5 does.
5. **Cap daily use** (APIs & Services → the API → **Quotas**, edit each *per day* limit):
   - **Places API (New)**: *Autocomplete* and *Get Place* requests per day → **330**. Every other request
     type → **0**; Convoy doesn't use them, and some cost over 10× more.
   - **Geocoding API**: *v3 requests* per day → **330**. The *v4* request types → **0**.
   - **Routes API**: *ComputeRouteMatrix elements* per day → **225** (31 × 225 = 6,975, within India's 7,000
     free; outside India, use **32**). *ComputeRoutes requests* per day → **0**; Convoy doesn't use them.

   330 a day is far more than a few riders use, and stays at or just over the 10,000 free a month (31 days ×
   330 = 10,230), so the most a copied key can cost is about $3 a month. When a cap is reached, search,
   pin names and arrival times switch to OpenStreetMap until the next day.
6. Add the key to `local.properties` in this folder (keep the existing `sdk.dir` line). That file isn't committed:
   ```
   MAPS_API_KEY=AIza...
   ```
7. Rebuild (next step).

**Fallback:** if Google Maps hasn't loaded 20 seconds after the phone comes online (wrong key, billing
switched off, expired card), the app switches to OpenFreeMap and says so. Anyone can also pick the map in
Settings; picking Google Maps again retries it. Search works the same way: if Google Places refuses
(e.g. "Permission denied" because Places API (New) isn't enabled on the key), that search uses
OpenStreetMap instead and says so. Pin names too: if Google can't name a spot, OpenStreetMap does. Arrival times
fall back to OpenStreetMap's free routing server, whose times ignore traffic: they say "*about*". On the
OpenFreeMap map, pin names and arrival times always come from OpenStreetMap (Google's terms only allow its
results on its map).

**Recent places:** places picked from search are listed when the search page opens (and while typing, if
the name matches). Picking one again sends no request at all. They're kept on the phone only: the latest 12,
and places that came from Google are forgotten after 30 days, as Google's terms require.

## 3. Build the APK

Double-click `build.cmd`, or run it from a terminal in this folder:

```
.\build.cmd
```

The build uses a self-contained toolchain in `%USERPROFILE%\android-dev`, so you don't need Android Studio.
The APK ends up at `Convoy.apk` in this folder.

## 4. Install on each phone

1. Get the APK: download `Convoy-<version>.apk` from the repo's **Releases** page on GitHub (or build it
   yourself, step 3). Send it to each phone (Google Drive, Telegram, USB cable…) and open it there.
2. Allow **Install unknown apps** for the app you opened it from. If Play Protect warns about an
   unknown developer, choose **Install anyway**. This is expected for an app that isn't from the Play Store.
3. Open Convoy and enter your name. One person taps **Start a new group** and shares the group link
   (**Share**, then **Invite a friend**). Everyone else taps the link and then **Join group**, or types the
   6-letter code. If a friend there has the same name, Convoy asks whether that was you, and else to pick another one.
4. Tap **Start ride** and allow location (**Precise**, *While using the app*) and notifications.
5. When asked, let Convoy run **unrestricted** in the background. Some phone makers also need:
   - **Xiaomi / Redmi / POCO**: App info → *Autostart* on, *Battery saver* → **No restrictions**
   - **Samsung**: App info → Battery → **Unrestricted**
   - **OnePlus / Oppo / Realme / Vivo**: App info → Battery → allow background activity / **No restrictions**
   - More: <https://dontkillmyapp.com>
6. **Settings** → During a ride → **Floating Halt** → **Allow**, then allow *Display over other apps*.

**Test it at home before the first ride.** Start a ride on two phones, call a halt on one, and check
that the other phone alarms and speaks within a few seconds. The caller should hear "… got it".

**Volume**: for a halt, an SOS, a suspected crash or a friend who has stopped, Convoy pauses the music and turns the
phone up, even from zero: to at least 60% in a headset (Android won't go much higher there without asking), or all the
way from the phone's own speaker. Your volumes and music come back when it has finished speaking. Other messages
(road calls, "Amit got it") keep your **media** volume. Two things Convoy can't change: the intercom's own volume
knob, and Do Not Disturb set to silence everything. So check with your helmet on that a halt is loud enough.

## On a ride

- **Starting out**: the first person to tap **Start ride** sends the others an invite. They tap **Join**
  in the notification and their ride starts. Nobody needs to open the app or type the code again.
- **Several groups**: you can be in more than one. **Settings** → **Groups** shows them: tap one to open it, or **Join or start a group** to add
  one. A group link adds that group too; you stay in the others.
  - You ride with one group at a time, the open one. Only they see you on the map and hear your halts. Switching waits until the ride is over.
  - **Invites and SOS come from all your groups**, and say which one. **Join** opens that group and starts your ride. An SOS reaches
    you even while you ride with another group: it's said out loud, and tapping it shows how to help.
  - Your name, your number and your medical details are the same in all of them. Change one, and every group has it.
  - Past rides shows the open group's rides, and every ride you were on with the others.
- **The same Convoy for everyone**: if not all of you have the same version, **Start ride** first shows who needs to update,
  as phones only understand what their version knows. **Ask them to update** sends a message with the link. You can start
  anyway; it isn't brought up again for 12 hours unless someone's version changes. Friends who haven't opened Convoy for
  two weeks don't count. Versions before 0.23.0 don't say which one they are, so they show as "*an older one*".
- **Before you leave**: tap **Where to?** to search, or hold the map, and pick **Destination**. From then on the large number is how long
  the whole way takes, with all its stops, and under it when you'd get there. Tap it for directions, to go somewhere else or to clear it.
  - A black circle on the map is riding, an outline isn't. Once you've moved the map, the crosshair puts you back in the middle.
- **Going somewhere else**: tap where you're going, then **Change**, and pick the new place. If there are stops to come, Convoy asks:
  **Keep** them for the same ride, or **Drop** them for a new trip. It changes for everyone at once, and friends who are riding
  hear it as one message. If the new place is one of the stops, that stop leaves the list: the ride now ends there.
  - **Clear route**, there and on the **Route** page, takes off the destination, the stops and the regroup point. It asks first.
  - **A finished route goes by itself**: 12 hours after someone was last at the destination, if nobody is riding and nothing was added
    to it since. Plans and trips that haven't got to their end stay.
  - Without a signal the destination and the route can't be changed. A change that got through an hour later would undo
    what friends did meanwhile.
- **A map for where there's no signal**: before the ride, **Offline map** at the top of the **Route** page. Convoy says what to tap and
  opens Google Maps where it saves maps, with everything from where you are to the destination in its box, stops and some
  room included. There, tap **Select your own map**, then **Download**. It's best done at home, on Wi-Fi: such a map can be a few hundred MB.
  - Check that the whole route is in the box. Convoy knows your places, not which road you'll take, and Google Maps only
    navigates without signal if all of the route is on the saved map. You can move and zoom it before you tap **Download**.
  - **Everyone saves their own**, and it's only for directions in Google Maps. Convoy itself still needs a signal, also for its own map.
  - One map goes to roughly 240 by 480 km. For a longer ride, Convoy opens it at the first stretch and says so.
  - Google doesn't let other apps save its maps, so Convoy can't do it for you, or tell whether you already have one.
- **Stops on the way**: pick a place the same way and tap **Stop** (up to 9). Convoy puts it where it adds the
  least distance, measured in straight lines. Once there's a stop, **Route** lists them all: the arrows change the
  order, for everyone, and **Add a stop** adds more. To drag them, tap **Drag stops instead** on that page; the
  arrows are easier with gloves on.
  - During a ride, tapping the time leads to your next stop. For any other, tap the place and then **Navigate**.
  - **Remove for all** asks first, and the answer is at the other end of the line: a double tap keeps the place.
  - **When you get there** (within 150 m and slow, or parked within 300 m for a minute), Convoy says "*You've reached
    Cafe Goodluck. Waiting for Ravi. 4.0 kilometers away.*" and friends hear "*Asha reached Cafe Goodluck.*". The last
    one in makes it "*Everyone's here.*"
  - **While you're there**, the next stop is ready with its **Go** button, in Convoy (tap the floating bubble to get
    there) and in a notification. Tap it when you set off.
  - **When you've gone 500 m**, Convoy says "*Next stop: Tiger Point.*", and whether anyone hadn't got to the last one yet.
  - **Everyone moves on by themselves.** A friend who's behind keeps the stop as their next one until they've been there.
    Riding past without stopping moves you on too, and so does stopping at a later one (that takes two minutes to
    count, so that a red light there on the way out doesn't).
  - Not going to one? Tap it, then **Skip for me**. **Remove for all** (tap it twice) takes it off the route. If your next
    stop changes because of someone else, Convoy tells you, as your directions still lead to the old one.
  - A friend waiting at a stop isn't reported as "stopped for 3 minutes". The destination and the regroup point work the
    same way, except that the destination stays until someone changes it or clears the route.
  - Two hours after the group has left a stop, it's off everyone's way; after 12 it's removed. Stops nobody got to stay
    for another day. A regroup point only counts for 12 hours.
  - Friends need 0.21.0 to see the stops. Older versions still show the destination and regroup point.
- **From Google Maps or WhatsApp**: in Google Maps, open a place (or a dropped pin, or a route) and tap **Share →
  Convoy**. Convoy finds the exact spot and offers **Set as destination**, **Add as a stop** or **Regroup here**, so one
  person sharing it sets it for everyone. Tapping a location in WhatsApp, or any `geo:` link, can open Convoy too, when
  the app asks which map to use; if it goes straight to Google Maps, share it on from there. A Google Maps link can also
  be pasted into Convoy's search box.
  - Tapping a Google Maps link always opens Google Maps: Android gives those links to Google's own apps, even if you
    switch them on for Convoy in Android's settings.
- **Arrival times**: the group's places show how long you still need, when you get there and how far it is by road
  ("*1 h 33 min · 10:19 PM · 64 km*"), by way of the stops you still have before them. The **Route** page shows each
  stretch by itself ("*32 min, 23 km*") next to the time you get there. Time spent at stops isn't counted. Tap one to see when **everyone** gets there, first to arrive
  first. The times are Google's, for two-wheelers and with traffic. If someone stops, their arrival moves later.
  - Convoy asks Google again every 5 to 15 minutes, for you while Convoy is on screen and for your friends only while
    you have that list open, plus once an hour for the way from each stop to the next. If Google can't say, you get a
    rough time without traffic, marked "*about*". On 14 test trips most of those were within 25%, but some were well off.
  - To work them out, Google (or OpenStreetMap's routing server) gets riders' positions, without names. Settings → Map
    says so too. They're always on.
- **The riding screen** is the map, how long until your next stop, **Talk**, **More** and **Halt**. Tap the time for directions in Google
  Maps. Tap **More**, or pull up, for the rest: heads-ups, halts with a reason, SOS, calling, the route, sharing and settings.
  - The map keeps you and your friends in view by itself, with how far they are or how long they've been stopped beside their name.
    Move or turn it yourself and it waits 20 seconds, or until you tap the crosshair; then north is up again. Tap a friend for their card.
  - **Halt** stays where it is while a card is open, such as a friend's or your fuel. Tapping it closes the card and calls the halt. It's
    out of sight only while you type, on the help card, on full pages such as **Route** and Settings, and under cards on a phone held sideways.
  - A friend's halt fills the screen in red. **X** puts it away; under **More**, **Call** then calls them.
  - Right after **Start ride**, **Halt** waits a moment, as they're in the same spot.
- **Calling a halt**: hold the floating bubble, or tap HALT in the notification, or use the app.
  **Cancel it** undoes it.
- **Halt from your intercom (beta, opt-in: Settings → During a ride)**: press pause, then play, about a second apart, on
  your Bluetooth intercom. Convoy silences the music and says "*Calling a halt in 5 seconds. Press play to cancel.*"
  Press once to cancel, or do nothing and the halt goes out. Either way the music carries on where it was.
  - With no music app open, the same two presses work, and one press on its own answers "where is everyone?"
    ("*Ravi: 1.1 kilometers behind you.*"). During a ride that replaces starting music from the intercom, and
    afterwards the button needs music started once from the phone before it controls it again.
  - Skipping songs, a normal pause, and directions or calls interrupting the music don't count. If Maps is just
    starting or finishing a sentence when you press, Convoy can't tell the two apart and ignores it: press again.
  - It needs **notification access**, which is how Android lets an app see whether music is playing or paused.
    Android warns that it covers reading your notifications; Convoy is set up to receive none (`MediaAccess` in
    the manifest). For apps from outside the Play Store, Android 13+ blocks it at first. Then: Settings →
    Apps → Convoy → ⋮ → **Allow restricted settings**, and allow it again.
  - Intercoms differ. Settings shows the latest presses Convoy noticed and what it made of them. The intercom's
    own FM radio, or music shared from a friend's intercom, doesn't go through your phone, so it can't work there.
- **Heads-ups without stopping**: **Slow down**, **Wait up**, **Bad road** and **Police**, under **More**.
  Everyone hears a chime and "*Ravi: police. 800 meters ahead of you.*", and sees it for a minute. No alarm,
  and nobody has to stop or answer. A call that only gets through minutes later (from a dead zone) isn't
  announced.
- **Hold to talk**: hold **Talk**, wait for the beep, talk, and let go. It plays in the helmet of
  everyone who's riding, after your name, however far away they are. Slide your finger away before you let go to cancel. 20 seconds
  is the most.
  - It records through your helmet's microphone if that's connected by Bluetooth, else the phone's. The helmet's takes a second or two
    to switch on, and music can't play through it meanwhile: it carries on afterwards.
  - While you hold it, it says who hears you. Friends need 0.31.0.
  - Missed it in the wind? What a friend said stays on the map for three minutes, with **Again**.
  - From a patch without signal it goes out later. If that's more than 10 minutes, it isn't played any more. An alarm interrupts it.
  - It's kept on the server for about 10 minutes (longer if your phone goes off before it has taken it away), where **anyone with the
    group code could hear it**, and on your friends' phones until their ride ends.
  - Android asks for the microphone the first time. It's only used while you hold the button.
  - Don't want it? Settings → During a ride → **Hold to talk**. Off, there's no button and you don't hear what friends say; they see that.
- **Break reminder**: after 2 hours on the road, Convoy says so, and names the next stop if there is one. Then every half
  hour until you've stopped somewhere for 10 minutes; a fuel stop or a red light doesn't count. Pick 1, 1½, 2 or 3 hours,
  or turn it off, in Settings → During a ride.
- **Fuel range** (off until you turn it on in Settings → Your bike → **Fuel range**): tap **Set fuel** at the top before you set off, or under **More**, and say what's
  in the tank, as litres and mileage or as the range your bike shows. Convoy counts it down as you ride and tells you at about 50 and
  20 km. Friends who have it on hear it too ("*Ravi has fuel for about 50 kilometers.*"), and everyone sees your range on your card.
  - The card says whether it's enough for the destination, and how far your friends' tanks go. **Find a pump** looks for petrol pumps
    in Google Maps.
  - Say once that it's a full tank, and from then on **Full tank** is one tap. **Added some** adds litres to what was left. When you
    stop for fuel, Convoy reminds you to tell it.
  - It's an estimate: your mileage varies, and kilometres ridden without Convoy only count if you enter odometer readings.
  - **Your real mileage**: fill up to the brim, tap **Full tank**, and do the same the next time. From the second time on, Convoy asks how
    many litres it took and works out what your bike really does ("*38 km/l since your last full tank*"). **Use 38** counts with that from
    then on; until you tap it, nothing changes. The question can be skipped.
    - Litres you add in between count too, if you tell Convoy with **Added some**. After **Other amount** or a range from the display it
      doesn't know how much went in, so it starts again from the next full tank.
    - It takes 100 km or more. Shorter tanks are added up.
    - Without odometer readings it only knows the kilometres you rode with Convoy, so riding without it makes the number too low. The
      card says so. With **Odometer readings** on, it asks for the odometer at the pump as well, and then it's right.
    - If the number is more than a third off what you'd filled in, it says what may be missing, and suggests keeping yours.
    - Your fill-ups stay on this phone.
  - **Before a ride**, the **Route** page says about how much fuel the way there takes, and there and back ("*About 4.5 litres, 9 there and
    back*"): the distance by road, by way of the stops, by your mileage. Back is taken to be as far as there.
  - **Fuel used**: with your mileage filled in, a ride says about how much fuel it took ("*About 2.2 litres of fuel*") when you end it
    and under **Past rides**. That's how far you rode by your mileage, or how far your odometer says if you noted it at both ends, so
    it's as good as the mileage you filled in. It's saved with the ride: a better mileage later doesn't change rides from before.
    Like the rest of a ride, **your group can see it**; under **More** you see your friends' too. Rides from before 0.43.0, and riders
    who only fill in the range from their display, have none.
  - It was on by default before 0.34.0. If you'd filled in your tank by then, it stays on.
- **Bike care** (Settings → Your bike → **Bike care**): fill in what you want to be reminded of; nothing is said about the rest.
  - **Chain**: every 300 to 1,000 km. **Service**: every 3,000 to 10,000 km, or after some months, whichever comes first. Say how
    many kilometres ago you last did it, and tap **Done now** the next time.
  - **Insurance** and **PUC** (the pollution certificate): the last day they're good for. Convoy mentions them 30 and 14 days before.
  - Kilometres are the ones you ride with Convoy, or what your odometer readings say if that's more: so if you ride without Convoy too,
    an odometer reading now and then keeps it right.
  - The reminder is on the map when you open Convoy, not during a ride. **Done** starts counting again; **✕** puts it off for three days.
    If you don't open Convoy, you aren't reminded.
  - It stays on your phone, and isn't shared with your group. A new phone starts empty.
- **Crash detection (beta, off by default: Settings → During a ride)**: a hard jolt at 25+ km/h followed by 20 seconds
  without riding on starts a loud 30-second countdown with a big **I'm OK** button (over Google Maps too, if
  Convoy may display over other apps). If nobody taps it, everyone gets "*Emergency! Asha may have crashed*"
  with her location. A pothole (jolt, then riding on) or a phone knocked over at a standstill doesn't count.
  The threshold is a first guess: Settings shows the strongest jolt of your latest ride, to tune it from real rides.
- **Calling a friend**: tap **Call** (during a ride it's under **More**), then their name. There's also a **Call** button on a friend's
  card and on their halt or SOS. With directions in front, tap the floating HALT button to get back to Convoy.
  - Each rider adds their own number once, in Settings → You → **Your phone number**. It's shared with your groups, so **anyone with
    their code can see it**; emptying the field takes it back.
  - For a friend who hasn't, tap **Add number** and pick them from your contacts. That number stays on your phone, and Convoy sees
    only the contact you pick. Once they add their own, that one is used.
  - Android asks once whether Convoy may make calls. If not, the phone app opens with the number filled in, one tap more.
  - It's an ordinary call from your SIM, so it needs mobile network and goes to your helmet like any other.
- **SOS**: everyone in the group gets it, riding or not. On a phone without a ride running it sounds like an alarm for half a
  minute, also on silent, even with Convoy closed. (That friend needs 0.29.0, and notifications allowed. Other halts only go to
  whoever is riding.) You hear "*Ravi's phone got it.*"
  - Their SOS stays on your screen until they cancel it or you dismiss it. **112 and medical details** on it opens a card with
    everything that helps: 112, their number, who to ring at home, directions, where they are to read out, and what a doctor
    would ask. It's also on any friend's card, in case their phone couldn't send an SOS.
  - **Call 112** opens the phone app with the number filled in: Android doesn't let apps place an emergency call themselves.
  - **Medical details** (Settings → SOS): blood group, allergies and who to ring at home. Fill in only what you want to share:
    **anyone with the group code can see it**. Emptying a field takes it back.
- **SOS by text (opt-in: Settings → SOS → Text your SOS)**: Convoy texts your SOS (yours, or from crash detection) from your SIM.
  The people you added yourself, family say, always get it: 30 seconds after you send it, so you can still cancel a tap by
  mistake, or at once after a crash, which has had its own countdown. Their numbers are kept on your phone only. Friends in the
  group who added their number (Settings → You) get it if their phone hasn't confirmed the SOS in those 30 seconds. The text says when the SOS was sent and
  where you are: "*SOS from Asha (Convoy) at 5:38 PM, 7 Dec: needs help. Location: https://maps.google.com/?q=…*".
  Without mobile network Android doesn't queue texts, so Convoy retries every minute for up to 30 minutes (while your ride runs);
  the time in the text tells the reader how old it is when it finally arrives. Cancelling a texted SOS
  texts the same people that it's cancelled. Normal SMS charges apply.
- **Letting family follow**: tap the group code at the top, or **Share** under **More** during a ride, pick which rides, and **Send link**. They open a web page with a map:
  where you are, how fast, where you're heading and when you get there, and an SOS if you send one. They don't need an app.
  - **This ride** shows only you. When you end the ride, the page says so and no longer where you are. You can make the link
    before you set off.
  - **Every ride** is one lasting link for the whole group: it shows everyone who's riding, now and on later rides. Everyone in the
    group sees in Convoy that it's on ("*family can follow*") and who made it, and anyone can **Stop** it, for everybody. Friends
    show up from 0.30.0.
  - **Whoever has a link can open it**, so send it to people you trust. It never shows the group code, phone numbers or medical
    details, and can't be guessed. With no news for a few minutes the page says so, and that it's usually a stretch without network.
- **Regrouping**: hold the map at a spot, then **Regroup**. Everyone gets an alert with the distance.
- **Ride trails**: everyone's path from the last 3 hours is drawn, yours in black and friends' in grey, so you can see who took a
  different road. Each phone draws them from the positions it receives, so nothing
  extra is stored and friends on older versions show up too. A trail starts when your Convoy started
  receiving, and is gone if Convoy is closed. After the ride, the whole ride's trails are in **Past rides**.
- **Getting to a friend** (say they've broken down): tap them on the map,
  then **Navigate**. Google Maps takes you to where they are at that moment; it doesn't follow them if they move.
- **End ride** when you're done. Location is only shared during a ride.
- **Past rides**: after **End ride**, Convoy shows everyone's trail on the map, with your distance, riding and
  stopped time, top and average speed, who rode with you and how many halts there were. **Share** sends it as
  an image. The group's rides are all under **Past rides** (at the top before a ride, or Settings → Rides), also the
  ones you weren't on:
  - Your trail is black and your friends' are grey, and each one ends in its rider's name. Tap a name under the map to turn that
    trail black and see their numbers.
  - If it's not your trail and numbers, the page says whose they are, also when your phone didn't save yours. So does the
    picture **Share** sends.
  - A ride is named after the destination if someone got there, else after the last stop they got to, else after the
    day ("*Sunday morning ride*"). **More**, then **Rename**, changes that for everyone.
  - **Odometer**: turn on Settings → Your bike → **Odometer readings** and Convoy asks for it when you start and end a ride. The
    number is filled in from your last reading and what you've ridden since, so mostly it only needs a look. The ride's
    page then says "*24,318 to 24,401*" under **More**; tap that to change it, or to add it to an older ride. Like the rest of
    a ride, your group can see it.
  - **Rides under 500 m aren't saved**, however long they ran.
  - **They're saved on the server for the whole group.** When you end a ride, your phone sends your own part:
    your numbers and your full trail, from your own GPS. Everyone's parts make up the ride, so a dead zone
    leaves no gaps once everyone's phone has had signal again (with Convoy open). **Anyone with the group code
    can see all of it, and Convoy has no way to delete it.** (The project's owner can, in the Firebase console
    under `groups/{code}/rides` and `trails`.)
  - Without signal a ride waits on your phone, also if you close Convoy, and rides you've opened before still open.
  - New phone or reinstalled? Join the group again with the same name and the rides are back. Convoy asks whether the rider
    with your name is you: tap **That's me**.
  - A friend on a version before 0.20.0 doesn't send their part. You then see what your phone received of them,
    with a thin straight line where it missed a stretch.
  - A ride carries on if Android restarts Convoy, or if you tap **Start ride** again within 30 minutes of it being
    closed. If the phone dies for good, the ride is kept up to there.
  - Riders count as one ride if they were out at the same time and came within 10 km of each other.
- **Trips**: a tour of several days is a ride per day, and afterwards those join into one. On any of its days, **More**, then
  **Make a trip**: the rides that follow on from each other (each starts near where the last one ended) are already in; tap one to
  take it out or put it in, give the trip a name, done. For everyone in the group, it's then one line in **Past rides**.
  - Its page has the whole trail with a mark for each night, and what all the days came to. Tap a friend's name for theirs.
    **7 days** lists the days; tap one for that day's own page. **Share** sends the whole trip as one picture.
  - The rides stay as they are. **More** on the trip changes its name or its days, or splits it up again: then the rides are back
    in the list. Anyone in the group can do that, and make trips.
  - If your phone didn't save one of the days, the page says which one isn't in your numbers.
  - The names of the towns come from OpenStreetMap: your phone asks its search service (Photon) what's at the places where the rides
    of a trip began and ended, once each. Without signal a trip works too, only without those names.
  - Friends on a version before 0.49.0 still see the days as single rides.
- **Your year in rides**: at the top of **Past rides**. Your kilometres month by month, the longest ride, who rode most and where you
  went, added up from the group's past rides. **Share** sends it as a picture, with your friends' names and kilometres on it.

Keep phones charging on the bike if you can: GPS every 3 seconds plus a screen uses a lot of battery. The screen uses the
most: with directions in your helmet you can turn it off, and everything carries on. Settings → During a ride shows how much
battery your latest ride used.

**Save battery (beta, off by default: Settings → During a ride)** makes it last longer. It works on your phone whether or not your
friends turn it on, and you can switch it during a ride:
- **Parked for two minutes**, Convoy looks for your position every 30 seconds instead of every 3, until the phone's motion
  sensor says you're off again.
- **While none of your friends has Convoy open**, your position is shared every 20 seconds instead of every 3, so the phone's
  radio gets a rest. The moment one opens it, it's back to every 3. Someone on a ride with a version before 0.26.0 counts as
  looking.
- **At 15% off the charger**, Convoy tells you, shares your position every 30 seconds and no longer keeps the screen on.
- Halts, an SOS, road calls and crash detection work the same all the time.

## Good to know

- **It needs mobile data.** In dead zones, friends show as "no signal". A halt you call there is queued
  and sent when you're back online (you'll hear "No signal").
- **Alerts only reach phones with a ride running.** Ride invites and an SOS are the exceptions: they arrive even
  with Convoy closed (as long as notifications are allowed for it). Android holds them back from a Convoy that was force-stopped.
- **Updates** (from 0.6.0): when a newer version is on the repo's **Releases** page, Convoy shows
  "*Convoy 0.7.0 is out*" on the map. Tap it, then **Update**: Convoy downloads it and Android asks
  "*Do you want to update this app?*". The first time, Android first asks to allow installs from Convoy
  (**Allow from this source**). Updates aren't offered during a ride, because installing restarts the app.
  Convoy looks at most hourly, when it comes to the front; Settings → **About** checks on demand.
- **Publishing an update**: raise `versionCode` and `versionName` in `app/build.gradle.kts`, build, and
  create a GitHub release tagged `v<versionName>` with the APK attached. The headlines of the
  `- **Headline.** details` points under a `## What's new` heading show in the app's update card, for
  every version since the one installed (so someone skipping a release still sees what it added; from
  0.12.0, older versions only show the newest release's). Drafts and pre-releases are never offered. Every phone is offered a release as soon as it's published.
- **Keep the signing key**: builds are signed with this computer's debug key
  (`%USERPROFILE%\.android\debug.keystore`), and Android only installs an update signed with the same key.
  A build from another computer has a different key: Convoy refuses it with a message, and friends would
  need to uninstall the old version first.
- **Tuning**: alert thresholds (3 min stop, 2 km gap, etc.) are in `Thresholds` in
  `app/src/main/java/app/convoy/Models.kt`.
- **Usage counts** (from 0.27.0): Convoy counts how often each rider uses what, per day: times opened, rides with their
  hours and kilometres, halts, features, and lookups on the shared Google key. **Never where you are, what you search for,
  or anything about your friends.** Each phone sends its own counts with its Convoy ID, your name and the version. Friends
  can't see them; whoever runs the Firebase project can.
  - It stays out of the way: counts are sent while Convoy is open and no ride is running. Without signal they wait on the
    phone, and it tries again until the server has them.
  - **To see them**: `tools\usage.cmd` (the last 30 days) or `tools\usage.cmd 7`. It only reads, and needs the project
    owner's Google sign-in (`gcloud auth application-default login`).
  - Reinstalling Convoy makes a new ID, so that person is listed twice from then on. People aren't put together by name, as
    two can have the same one. Lookups are counted when asked for, so Google's own total can differ a little.
  - It needs the `usage` part of `database.rules.json`. Until that's deployed, the counts wait on the phones.
- **Services used**: Firebase (positions, halts and past rides; Cloud Functions and Cloud Messaging for ride invites and SOS), Google Maps (map and navigation), OpenFreeMap (fallback
  map tiles), Google Places and Geocoding (search and pin names), and Photon by Komoot (fallback search and pin
  names, towns on a trip), GitHub Releases (updates), and Firebase Hosting (the group link page, and the page family follows a ride on; that one gets its map from OpenFreeMap and its map software from jsDelivr, neither of which is told whose ride it is). All are free at this scale.
- **Building on another computer**: its signing key has a different SHA-1. Add that fingerprint to the Maps
  key's Android restriction too, or Google Maps won't load there (and the app falls back to OpenFreeMap).
  Its SHA-256 also goes in `hosting/.well-known/assetlinks.json`, or group links open the web page
  instead of Convoy.

## Checking changes (development)

Three layers, fastest first:

| What | Command | Checks |
|---|---|---|
| Logic tests | `gradlew testDebugUnitTest` | Alert rules: halts, acknowledgements, road calls, stopped riders, gaps (`AlertEngineTest`, `RoadCallsTest`); being in several groups (`GroupsTest`, `SwitchGroupTest`); telling a crash from a pothole (`CrashDetectorTest`, `CrashCountdownTest`); when and what an SOS text says (`SosTextsTest`, `SosSettingsTest`); an SOS on a phone that isn't riding, and the help card (`SosPushTest`, `HelpCardTest`); what family gets to see of a ride (`FamilyLinkTest`); hold to talk: what's played, who hears it, and the button (`TalkTest`); when the bike needs something (`CareTest`); adding up a year of rides (`YearInRidesTest`); which number a friend is phoned on (`PhoneCallsTest`); telling a halt on the intercom from skipped songs and interruptions (`IntercomHaltTest`, `IntercomSettingsTest`); ride trails (`TrailsTest`); adding up a ride from noisy GPS (`RideSummaryTest`); recording past rides, getting them to the server with and without signal, and making one ride of everyone's parts (`PastRidesTest`, `GroupRidesTest`, `PastRidesScreenTest`); making a trip of several of them (`TripsTest`, `TripScreensTest`); turning the volume up for a halt and back, and the switch for it (`LoudnessTest`, `LoudHaltsSettingTest`); who gets a ride invite (`RideInvitesTest`); pin names (`PlaceNamesTest`); reading releases and when to offer an update (`UpdatesTest`, `UpdateBannerTest`); recent places (`SearchHistoryTest`); locations shared from Google Maps and WhatsApp (`MapLinksTest`, `SharedPlaceTest`); group links (`JoinLinksTest`, `SwitchGroupTest`); counting what's used, and sending it without getting in the way of a ride (`UsageTest`) |
| Database rules | `firebase emulators:exec --only database --project demo-convoy "node tools/test-rules.js"` | Who may read and write what in `database.rules.json`, on a database running on the PC. Run it before deploying the rules |
| Family's web page | `node tools/test-live-page.js` | What `hosting/live.html` says during, before and after a ride, for one rider and for a group |
| Cloud Functions | `node tools/test-functions.js`, or `firebase emulators:exec --only database,functions --project demo-convoy "node tools/test-functions.js live"` | What gets pushed to phones, and when. The second also runs the functions on the PC, which then print what they'd push |
| Screen renders | `gradlew recordRoborazziDebug` | Draws every screen/state to `app/build/screenshots/` on the PC, with fake data and a placeholder map |
| Real app on virtual phones | `tools\emulators.cmd`, then the helpers in `tools/device.sh` | Install, tap through, fake GPS, a halt between two phones over real Firebase, logs, crashes |

`tools/device.sh` (Git Bash): `source tools/device.sh`, then `use emulator-5554`, `install Convoy.apk`,
`grant_all`, `launch`, `tap_id start_ride`, `gps 18.52 73.85 14`, `shot build/device/x.png`, `logs`, `crashes`.
Elements are found by their test tags. `logs` shows every alert the app decided on (tag `Convoy`).

**Crash reports** from real phones go to Firebase console → **Crashlytics**, with the recent log lines attached.

The virtual phones use Google's emulator hypervisor driver (AEHD), which Google retires on 31 Dec 2026.
After that, switch to Windows Hypervisor Platform: *Turn Windows features on or off* → tick
**Windows Hypervisor Platform** → reboot, then uninstall AEHD with
`%USERPROFILE%\android-dev\dl-aehd\aehd\silent_install.bat -u`.

## Code map

| File | What it does |
|---|---|
| `Ride.kt` | Group state + Firebase reads/writes (database layout documented at the top) |
| `RideService.kt` | Foreground service during a ride: GPS, publishing, carrying out alerts |
| `AlertEngine.kt` | Decides when to alert (halts, acks, stopped riders, gaps); pure logic, unit-tested |
| `Alerts.kt`, `Loudness.kt` | Alarm tone, vibration, text-to-speech, notifications; turning the phone up for halts and back down |
| `HaltBubble.kt` | Floating Halt button drawn over other apps |
| `CrashDetector.kt`, `CrashOverlay.kt` | Crash detection: jolt at speed then no movement (pure logic, unit-tested), and its countdown over other apps |
| `IntercomHalt.kt`, `IntercomButtons.kt` | Halt from the intercom: spotting pause-then-play (pure logic, unit-tested), and watching the music, silencing it and taking the button for the countdown |
| `PhoneCalls.kt` | Speed dial: whose number is known, placing the call, and the card for it |
| `SosTexts.kt`, `SmsOutbox.kt` | SOS by text: when an SOS is texted, what it says and who gets it (pure logic, unit-tested), and sending with retries |
| `SosPush.kt`, `SosAlarm.kt` | A friend's SOS on a phone that isn't riding: who it's for, and the siren (its sound is made by `tools/siren.js`) |
| `HelpCard.kt`, `Medical.kt` | The card with 112, where a friend is and their medical details; filling in your own |
| `RideScreen.kt` | Main screen: `RideScreen` wires live data to `RideContent`, the pure UI the screenshot tests draw |
| `InkRide.kt`, `InkBefore.kt` | What's on the map during a ride and before one |
| `InkKit.kt`, `Cards.kt` | What the screens are made of (numbers, words, bars, fields), and the cards about a place or a friend |
| `MapMarks.kt`, `KeepInView.kt` | What friends and places look like on the map; keeping everyone in view |
| `SettingsScreen.kt`, `SearchScreen.kt` | Full-page settings and place search, drawn over the map |
| `Theme.kt` | The look, "Ink": black, white and one red, Geist for everything, and the icons that are left |
| `RideMap.kt` | Which map to show (Google or OpenFreeMap fallback), shared camera controls |
| `Trails.kt` | Ride trails: each rider's recent path, built from the positions this phone receives (pure logic, unit-tested) |
| `RideSummary.kt`, `SummaryCard.kt` | What a ride comes to: adding it up from this phone's GPS (pure logic, unit-tested), and the shareable card |
| `PastRides.kt`, `PastRidesScreen.kt` | Past rides: recording everyone's path as the ride goes, sending mine to the group, keeping a copy on the phone; the list and a ride's page |
| `Trips.kt`, `TripScreens.kt` | Trips: which rides make one, what they come to, town names, which names fit on the map (pure logic, unit-tested); choosing the rides, the trip's page and its picture |
| `YearInRides.kt` | A year of rides added up (pure logic, unit-tested), and the picture of it |
| `GroupRides.kt` | One rider's part in a ride, making rides out of everyone's parts, names, trails as short text (pure logic, unit-tested) |
| `RideServer.kt` | Past rides in the Firebase database |
| `GoogleRideMap.kt` | Google Maps in our own styles (`res/raw/map_ink*.json`); detects a map that never loads |
| `LibreRideMap.kt` | MapLibre + OpenFreeMap fallback map |
| `MainActivity.kt` | App entry, join/create group and setup screens |
| `Search.kt` | Place search: Google Places (New) with OpenStreetMap fallback, one billing session per search |
| `MapLinks.kt` | Reads a location shared from another app: Google Maps links, `geo:` links, coordinates (pure logic, unit-tested) |
| `SearchHistory.kt` | Recent places picked from search, kept on the phone (Google ones for 30 days) |
| `Groups.kt`, `GroupCards.kt` | The groups I'm in: the list on this phone and what each is called (pure logic, unit-tested); their page, its line in Settings, and the cards for joining another |
| `PlaceNames.kt` | Names for dropped pins: Google Geocoding (on Google's map) with OpenStreetMap fallback |
| `Updates.kt` | In-app updates: finds a newer release on GitHub, downloads and checks it, opens Android's installer |
| `UpdateUi.kt` | The "new version" notice and card (the Settings row is in `SettingsScreen.kt`) |
| `OfflineMap.kt` | What Google Maps is opened at to save a map of the way (the area is pure logic, unit-tested), the card that says what to tap, and the hand-over |
| `Platform.kt` | Google Maps hand-off, Photon (OpenStreetMap) search, HTTP, permission/settings helpers |
| `RideInvites.kt` | Ride invites: who sends one, who sees one, reading the push message; pure logic, unit-tested |
| `Usage.kt` | Counts how often each rider uses what, and gets that to the server in the background (unit-tested) |
| `tools/usage.js` | Prints those counts per person |
| `ConvoyMessagingService.kt` | Receives the pushes (even with Convoy closed) and shows the Join or SOS notification |
| `JoinLinks.kt` | Group links: what Share sends, and reading a link that opened Convoy |
| `FamilyLink.kt` | The links family follows a ride on: what their page is told, and the share card |
| `Care.kt`, `CareUi.kt` | Bike care: what's due when and how that reads (pure logic, unit-tested); its page and the reminder on the map |
| `Talk.kt`, `TalkUi.kt` | Hold to talk: recording (through the helmet if it can), sending, playing what friends say; the button and its cards |
| `functions/index.js`, `functions/messages.js` | The only server code: turns "ride started" and an SOS in the database into a push to the group |
| `hosting/` | The group link page, the page family follows a ride on (`live.html`), a page for addresses that lead nowhere, their shared look (`convoy.css`, the Geist font) and `assetlinks.json` (`firebase deploy --only hosting`) |
| `database.rules.json` | Firebase security rules (`firebase deploy --only database`, or paste into the console) |
