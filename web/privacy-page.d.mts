import type { Plugin } from 'vite';
export function markdownToHtml(md: string): string;
export function privacyPage(md: string, appName: string): string;
export function privacyPlugin(o: { policyPath: string; appName: string }): Plugin;
