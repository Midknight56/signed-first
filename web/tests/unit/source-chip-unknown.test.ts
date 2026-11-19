// @vitest-environment jsdom
// R40 parity (SF-IOS-GAPS I22): a stored source of UNKNOWN (no side reported by the SDK) shows "Source not reported" on
// the chip, never "In the cloud" or "On this device". See source-not-reported.test.ts for where UNKNOWN is stored.
import { it, expect } from 'vitest';

it('the chip says Source not reported for UNKNOWN, never In the cloud or On this device', async () => {
  const { chipLabel, sourceKind } = await import('../../src/ui/core');
  expect(sourceKind('UNKNOWN')).toBe('unknown');
  expect(chipLabel(sourceKind('UNKNOWN'))).toBe('Source not reported');
  expect([chipLabel(sourceKind('IN_CLOUD')), chipLabel(sourceKind('ON_DEVICE'))]).toEqual(['In the cloud', 'On this device']);
});
