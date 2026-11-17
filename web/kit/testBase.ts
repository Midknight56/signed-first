// Golden case runner: the same fixture files run on web, Android and iPhone.

export interface GoldenCase<I, O> {
  name: string;
  input: I;
  expected: O;
}

export interface GoldenFailure<O> {
  name: string;
  expected: O;
  actual: unknown;
}

const deepEqual = (a: unknown, b: unknown) => JSON.stringify(a) === JSON.stringify(b);

export async function runGolden<I, O>(
  cases: Array<GoldenCase<I, O>>,
  fn: (input: I) => O | Promise<O>,
  equal: (actual: unknown, expected: O) => boolean = deepEqual,
): Promise<Array<GoldenFailure<O>>> {
  const fails: Array<GoldenFailure<O>> = [];
  for (const c of cases) {
    let actual: unknown;
    try {
      actual = await fn(c.input);
    } catch (e) {
      actual = { thrown: e instanceof Error ? e.message : String(e) };
    }
    if (!equal(actual, c.expected)) fails.push({ name: c.name, expected: c.expected, actual });
  }
  return fails;
}
