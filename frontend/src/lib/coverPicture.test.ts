// Run in frontend/ with: node --test src/lib/coverPicture.test.ts
// Needs Node 22.18 or newer, which runs TypeScript directly.
// @ts-expect-error the project has no @types/node
import { test } from "node:test";
// @ts-expect-error the project has no @types/node
import assert from "node:assert/strict";
// @ts-expect-error Node needs the extension, the project's tsconfig does not allow it
import { firstPicture, fitWithin } from "./coverPicture.ts";

test("scales the longest side down and keeps the proportions", () => {
  assert.deepEqual(fitWithin(4000, 3000), { width: 1600, height: 1200 });
  assert.deepEqual(fitWithin(3000, 4000), { width: 1200, height: 1600 });
});

test("never scales up", () => {
  assert.deepEqual(fitWithin(800, 600), { width: 800, height: 600 });
  assert.deepEqual(fitWithin(1600, 1), { width: 1600, height: 1 });
});

test("extreme proportions keep at least one pixel", () => {
  assert.deepEqual(fitWithin(10000, 1), { width: 1600, height: 1 });
});

test("finds the picture among pasted files", () => {
  const png = { type: "image/png" };
  assert.equal(firstPicture([{ type: "text/html" }, png]), png);
  assert.equal(firstPicture([{ type: "text/plain" }]), null);
  assert.equal(firstPicture([]), null);
});
