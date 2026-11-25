# Keyboard open, Android (25 Nov 2026)

320 x 568 dp, text at 200%, the phone's 24 dp status and 48 dp navigation bars, the model download running, a 260 dp
keyboard. A screen test on the PC, not a real phone. Test: `ScrollRoomKeyboardTest`.

| Screens | Result |
| --- | --- |
| 10 with a text field: setup, new job, ask, line (2), price item, rates, clause, sign, price book | Each focused field shows as tall as it is, above the keyboard; every scroll area keeps 142 dp or more; the main button shows whole. |
| 5 tab screens with no field | Every scroll area keeps 142 dp or more. |

No change to the app. Control: with the frame from before the tab rows waited for the keyboard, the price book fails
(the page is 85 dp).
