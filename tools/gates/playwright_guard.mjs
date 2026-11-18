// Playwright globalSetup: `globalSetup: '../tools/gates/playwright_guard.mjs'` in web/playwright.config.ts.
// Runs once (not per worker), so a direct `npx playwright test` also stops while a game is up: exit 3 "NOT RUN: game up".
import { holdIfGameUp } from './_common.mjs';

export default function playwrightGuard() {
  holdIfGameUp('playwright');
}
