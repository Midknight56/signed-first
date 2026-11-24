# iPhone UI overhaul receipts

Each picture has four parts, left to right: the board at 390 pt in light, the simulator in light, the board in dark,
the simulator in dark. The simulator is an iPhone 17 size device on iOS 26, launched with
`-fakeModel -reset -seed -offline -screen <name>`. Offline is why the chip says "waiting for signal" where the board says "Saved".

| Screen | Picture |
| --- | --- |
| 01 Home | ios-home.png |
| 02 Job | ios-job.png |
| 03 Price card | ios-card.png |
| 04 Sign | ios-sign.png |
| 05 Signed | ios-signed.png |

## 320 pt with text at 200%

`ios-320-<screen>.png`: the same screens at the debug width of 320 pt (`-width 320`) with the text size at
Accessibility L (body near 200%), light mode.

## App icon

The home screen icon is the board's icon (`signed-first-icon.svg`). `ios/tools/app_mark.py` keeps the vector in the
`AppMark` image set and drops the metadata block. Launch the debug app once with `-renderIcon <path>/icon-1024.png` to
draw the 1024 picture, opaque, from it (`AppIconTests`). The board's header shows no mark, so the header has no tile.

