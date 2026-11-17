// Entry point: build the world, the model calls and the screens.
import { render } from 'preact';
import './theme/tokens.css';
import './styles.css';
import { makeWorld } from './app/world';
import { Ai } from './app/ai';
import { app, waitingCount } from './ui/core';
import { App, ui } from './ui/app';

async function start(): Promise<void> {
  const w = await makeWorld();
  app.w = w;
  app.ai = new Ai(w, ui);
  w.jobStore.subscribe((jobs) => (waitingCount.value = jobs.filter((j) => j.status !== 'done' && j.status !== 'removed').length));
  render(<App />, document.getElementById('app')!);
}

void start();
