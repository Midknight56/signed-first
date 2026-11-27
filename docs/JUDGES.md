# Testing Signed First

Signed First is for renovation contractors. The client asks for an extra. You type it. The app prices it from your
own price book and rates. The client signs on the glass before the work starts, even with no signal.

## Open it

- Web: `https://signed-first-mk.web.app` in Chrome on a computer or a phone.
  On a phone the cloud drafts each extra.
- Android: The `signed-first.apk` file is uploaded with the entry. Install it on an Android phone running Android 8 or newer. See **Install on Android** below.
- iPhone: there is no TestFlight link. Build the app from this repo on a Mac with Xcode, as **iPhone** in README.md.

## Logins

None. The app signs you in by itself with a guest account the first time it opens. No account, key or payment is
needed.

## Install on Android

1. Download `signed-first.apk` on the phone. Open it from the download notice, or from **Files**, **Downloads**.
2. Android says "For your security, your phone currently isn't allowed to install unknown apps from this source."
   Press **Settings**, turn on **Allow from this source**, then go back. If the phone shows the file list again,
   open `signed-first.apk` again. Some phone makers word this a little differently.
3. "Do you want to install this app?" Press **Install**.
4. "App installed." Press **Open**.
5. The first card reads "Price the extra." The test steps below are the same on Android.

The cloud steps check that the app runs on a real phone with Google Play services (Firebase App Check with Play
Integrity). They do not run on an Android emulator. Everything on the phone itself still works there.

## Test steps (web)

1. The first screen shows three short lines ("Price the extra.", "Get it signed.", "Works with no signal."). On a
   computer they sit side by side: press **Set up**. On a phone they are three cards: press **Next**, **Next**, then
   **Set up**.
2. Press **Use a ready workspace** ("A price book and one job, ready to try."). The saved orders are examples.
   If guest sign in fails on web, press **Try again** when you have signal.
3. The **On device model** screen opens. It says whether your Chrome can draft on the device. What it needs: "Chrome
   148 or later on a computer, 22 GB free, and more than 4 GB of video memory, or 16 GB of memory and 4 processor cores." (https://developer.chrome.com/docs/ai/prompt-api)
   You can open it again from **Settings**, **Models**.
   No Chrome flags are needed. On 17 Nov, Chrome 157 on a Windows PC, in a new profile with no flags, offered the
   model; **Download the model** on this screen fetched it in about 4 minutes. To try the cloud first, press
   **Continue**. On a phone the screen says "This browser has no on device model. Drafts use the cloud when you
   have signal." Press **Continue**.
4. On **Home**, press **New extra**. Type: `add two pot lights in the hall, client supplies fixtures, adds one day`.
   Press **Draft the extra**. On your first cloud request, the app asks "For adults using this for work. Are you 18 or older?"
   Press **Yes**. When **Words for the cloud** opens, read the words and press **Send these words**.
5. The price card shows each line, the labour, materials, markup and tax, the **Total**, and **Days added**. The app
   works out the price from the lines and the price book. On 17 Nov this note priced at
   **Total +$372.60** with **Days added 1**, both in the cloud and on the device with the network off.
   On web and Android, **For the client** says who supplies each item. Look for
   `You supply: Pot light fixture. We supply: other materials, $30.00.`
   The device writes about the work. The app adds the supplies, the price and the days to the note you sign.
6. Before you sign, run the second reader (a second cloud model that checks the note for missing work). It needs
   its own yes, so a fresh price card says **Second reader is off**. Press **Second reader is off**. If the app asks
   your age, press **Yes**. Read the words and press **Send these words**. Wait for the result on the price card:
   **No missing work found**, or one line for each thing the note asked for that the price leaves out, such as
   **Also asked: ...** with **Add it**.
7. Press **Check the details**, read the sheet, and press **These details are right**. Press **Get it signed**.
8. Tick **The work has not started.** Sign with the mouse, or a finger on a phone. Press **Sign**. Then press **Share the PDF**. On a
   computer the PDF downloads. On a phone the share menu opens.
9. To see the device path with no signal: turn the network off and repeat step 4 (only if your Chrome has the model).

## What each AI path shows

| Path | When | What you see |
| --- | --- | --- |
| On the device | Chrome with the model ready | The card says "Drafting on this device". Each answer carries the chip **On this device**. |
| In the cloud | No model, and signal | The card says "Drafting in the cloud". The chip says **In the cloud**. **Settings**, **What goes up** shows the exact words sent. |
| By the app or by you | No model and no signal, or a line you typed | The chips say **By the app** or **Typed by you**. |
| Second reader | You approve a second cloud check | "No missing work found", "Also asked: ..." with **Add it**, or "Second reader: waiting for signal". |
| Free limit used up | The day's free cloud requests are gone | "Waiting for the cloud. Today's free limit is used up." The app goes on, on the device or by hand. |

The cloud is for people 18 or older in the [196 supported regions](../shared/rules/cloud-regions.json).
Elsewhere the app says "Cloud is not offered in your region." and drafts on the device or by hand.

## More

- **Settings**, **Models**, **Check now** fetches the latest settings. If the check fails, the app keeps the last settings.
- **Settings**, **What goes up**, **Model requests** shows waiting drafts. Open **Edit words**, change the work and press **Save**.
  The waiting draft uses the new words.
- **Settings**, **What goes up**, **Account sync** lists the records saved to your cloud account. The contact reader works on this
  device. Saved client contact details sync with the job.
- **Ledger** (bottom bar, or **Settings**, **Ledger**): each model call and which side answered it.
- On the job, press **Export**: **Ledger as CSV** or **Ledger as PDF**.
- **Settings**, **Delete my data**: removes your test data.

## Android and iPhone

- Android: A phone with an on device model drafts with no signal;
  any other phone says "This phone has no on device model. Drafts use the cloud when you have signal."
- iPhone: there is no TestFlight link. Build the app from this repo on a Mac with Xcode, as **iPhone** in README.md. With Apple Intelligence on, the iPhone drafts on the device. Without it the
  app says "This device does not have Apple Intelligence. Drafts use the cloud when you have signal."
