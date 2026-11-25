# Keyboard open, web (25 Nov 2026)

320 x 568, text at 200%, 260 px keyboard (308 px of screen left), headless browser, not a real phone.
Test: `web/tests/e2e/keyboard-320.spec.ts`.

| Screens and sheets with a text field | Result |
| --- | --- |
| 24: setup (2 states), new job (2), job edit, ask, preview sheet edit, card edit note, line edit and new (4), sign (2), void sheet, price book (2), item (4), rates (2), clause | Each field with focus is whole with nothing on it. Each main or delete button is reached by scrolling, whole and uncovered. |

No change to the app. Control (in the same test file): with the top bar and tab bar forced to stay on screen, 5 of 6
screens fail, the tab bar over the field.

Seen in the same run and fixed (red first in reach-320): the two rows of choices (price item kind, What goes up lists) put
their words 1 to 6 px from the button's side at 200% text, and What goes up marked no chosen list. Picture:
`choice-rows.png`.
