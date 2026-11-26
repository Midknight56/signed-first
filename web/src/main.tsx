// Entry point: build the world, the model calls and the screens.
import { render } from 'preact';
import './theme/tokens.css';
import './styles.css';
import { makeWorld } from './app/world';
import { keepFonts } from './app/files';
import { Ai } from './app/ai';
import { app, waitingCount } from './ui/core';
import { App, ui } from './ui/app';
import { startServiceWorker } from '../kit/serviceWorker';
import { swState, swApply } from './ui/core';

async function start(): Promise<void> {
  const w = await makeWorld();
  app.w = w;
  app.ai = new Ai(w, ui);
  w.telemetry.log('app_open', { platform: 'web', first_run: String(!w.db.prefs().tourDone) });
  // Test builds only: the end to end tests read the event ring.
  if (w.fake) Object.assign(globalThis, { __testEvents: () => ({ names: w.events.map((e) => e.name).reverse(), refused: w.telemetry.refused() }) });
  w.jobStore.subscribe((jobs) => (waitingCount.value = jobs.filter((j) => j.status !== 'done' && j.status !== 'removed').length));
  render(<App />, document.getElementById('app')!);
  void keepFonts();
  // The offline shell, built apps only (the dev server's files change on every edit; the browser tests run on it).
  if (!import.meta.env.DEV) {
    const sw = await startServiceWorker(navigator, w.signal, { onChange: (s) => { swState.value = s; } });
    if (sw) swApply.run = () => sw.apply();
  }
}

void start();
