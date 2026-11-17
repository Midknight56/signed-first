// Entry point: build the world, the model calls and the screens.
import { render } from 'preact';
import { effect } from '@preact/signals';
import './styles.css';
import { makeWorld } from './app/world';
import { Ai } from './app/ai';
import { app, waitingCount } from './ui/core';
import { App, ui } from './ui/app';

async function start(): Promise<void> {
  const w = await makeWorld();
  app.w = w;
  app.ai = new Ai(w, ui);
  const pal = new URLSearchParams(location.search).get('palette');
  effect(() => {
    document.documentElement.dataset.palette = pal ?? w.db.state.value.prefs.palette ?? 'A';
  });
  w.jobStore.subscribe((jobs) => (waitingCount.value = jobs.filter((j) => j.status !== 'done' && j.status !== 'removed').length));
  render(<App />, document.getElementById('app')!);
}

void start();
