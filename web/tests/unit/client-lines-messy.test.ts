import { expect, it } from 'vitest';
import fixtures from '../../../shared/fixtures/messy-reads.json';
import { answerJson } from '../../kit/answerJson';
import { checkClientFields } from '../../src/domain/checks';

it.each(fixtures)('$id requires a shared reader for key and value lines', ({ input, raw }) => {
  expect(answerJson(raw)).toBeUndefined();
  expect(checkClientFields(raw, input).nothingFilled).toBe(true);
});
