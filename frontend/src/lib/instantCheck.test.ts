// Run in frontend/ with: node --test src/lib/instantCheck.test.ts
// Needs Node 22.18 or newer, which runs TypeScript directly.
// @ts-expect-error the project has no @types/node
import { afterEach, beforeEach, mock, test } from "node:test";
// @ts-expect-error the project has no @types/node
import assert from "node:assert/strict";
import type { ListingCheckDto } from "../generated/models";
import type { CheckState, InstantCheckOptions } from "./instantCheck";
import {
  CHECK_DELAY_MS,
  CHECK_TIMEOUT_MS,
  createInstantCheck,
  // @ts-expect-error Node needs the extension, the project's tsconfig does not allow it
} from "./instantCheck.ts";
// @ts-expect-error Node needs the extension, the project's tsconfig does not allow it
import { checkTarget } from "./listingDates.ts";

const ROOM = "https://www.airbnb.com/rooms/";
const DATES = "?check_in=2027-07-03&check_out=2027-07-10";
const A = `${ROOM}1${DATES}&adults=4`;
const B = `${ROOM}2${DATES}&adults=4`;

function answer(
  total?: number,
  guests: number | undefined = 4
): ListingCheckDto {
  const price = total === undefined ? undefined : { total, guests, nights: 7 };
  return {
    outcome: "CHECKED",
    availability: {
      status: total === undefined ? "BOOKED" : "FREE",
      checkedAt: new Date(),
      price,
    },
  };
}

/** A form with its price field (null while empty), and a server whose answers the test gives by hand. */
function openForm(
  options: Partial<InstantCheckOptions> = {},
  initialPrice = 0
) {
  let price: number | null = initialPrice;
  const calls: {
    link: string;
    signal: AbortSignal;
    resolve: (dto: ListingCheckDto) => void;
    reject: (error: Error) => void;
  }[] = [];
  const states: CheckState[] = [];
  const check = createInstantCheck({
    initialLink: "",
    targetOf: checkTarget,
    check: (link: string, signal: AbortSignal) =>
      new Promise((resolve, reject) =>
        calls.push({ link, signal, resolve, reject })
      ),
    onState: (state: CheckState) => states.push(state),
    getPrice: () => price,
    setPrice: (value: number) => (price = value),
    ...options,
  });
  const form = {
    calls,
    check,
    get price(): number | null {
      return price;
    },
    get state(): string {
      return (states.at(-1) ?? check.initialState).kind;
    },
    links: () => calls.map((call) => call.link),
    /** Enters a link and waits until it is checked */
    enter(link: string) {
      form.check.setLink(link);
      mock.timers.tick(CHECK_DELAY_MS);
    },
    type(value: number | null, unreadable = false) {
      price = value;
      form.check.priceTyped(unreadable);
    },
    async answer(index: number, dto: ListingCheckDto) {
      calls[index].resolve(dto);
      await settle();
    },
  };
  return form;
}

async function settle() {
  for (let i = 0; i < 10; i++) await Promise.resolve();
}

beforeEach(() => mock.timers.enable({ apis: ["setTimeout"] }));
afterEach(() => mock.timers.reset());

test("checks once, 0.8 s after the last change", () => {
  const form = openForm();
  form.check.setLink(A);
  mock.timers.tick(CHECK_DELAY_MS - 1);
  form.check.setLink(B);
  mock.timers.tick(CHECK_DELAY_MS - 1);
  // An irrelevant change is a change too while the user is still editing
  form.check.setLink(` ${B}&source=x `);
  mock.timers.tick(CHECK_DELAY_MS - 1);
  assert.equal(form.calls.length, 0);
  mock.timers.tick(1);
  assert.deepEqual(form.links(), [`${B}&source=x`]);
  assert.equal(form.state, "checking");
});

test("does not check on opening, nor when the first link comes back", () => {
  const form = openForm({ initialLink: A });
  form.check.setLink(A);
  mock.timers.tick(CHECK_TIMEOUT_MS);
  form.check.setLink(ROOM);
  form.enter(A);
  assert.equal(form.calls.length, 0);
  assert.equal(form.state, "nothing");
});

test("shows what is known about the first link, without filling it in", () => {
  const { availability } = answer(785);
  const form = openForm({ initialLink: A, initialAvailability: availability });
  assert.deepEqual(form.check.initialState, { kind: "answered", availability });
  assert.equal(form.price, 0);
});

test("ignores links that cannot be checked", () => {
  const form = openForm();
  for (const link of [
    `${ROOM}1`,
    `https://www.airbnb.com/s/Rome/homes${DATES}`,
    `https://example.com/p/1${DATES}`,
    "https://www.novasol.com/p/1?start=03-07-2027&nights=7",
    `https://www.booking.com/hotel/at/x.html?checkin=2027-07-03&checkout=2027-07-10`,
    "nonsense",
    "",
  ]) {
    form.enter(link);
    assert.equal(form.state, "nothing", link);
  }
  assert.equal(form.calls.length, 0);
});

test("checks share links with dates", () => {
  const form = openForm();
  form.enter("https://www.airbnb.com/l/abc");
  form.enter(`https://www.airbnb.com/l/abc${DATES}`);
  form.enter(`https://www.airbnb.com/h/my-house${DATES}`);
  assert.equal(form.calls.length, 2);
});

test("checks again only for another listing, dates or guests", async () => {
  const form = openForm();
  form.enter(A);
  await form.answer(0, answer(1005));
  form.enter(`${A}&source=x`);
  form.enter(`https://de.airbnb.com/rooms/1/${DATES}&children=0&adults=4#x`);
  assert.equal(form.calls.length, 1);
  assert.equal(form.state, "answered");
  assert.equal(form.price, 1005);

  form.enter(`${A}&pets=1`);
  form.enter(A.replace("adults=4", "adults=2"));
  form.enter(A.replace("07-10", "07-11"));
  assert.equal(form.calls.length, 4);
});

test("returning to an earlier link reuses its answer", async () => {
  const form = openForm();
  form.enter(A);
  await form.answer(0, answer(1005));
  form.enter(B);
  await form.answer(1, answer(300));
  assert.equal(form.price, 300);

  form.check.setLink(A);
  assert.equal(form.state, "answered");
  assert.equal(form.price, 1005);
  mock.timers.tick(CHECK_TIMEOUT_MS);
  assert.equal(form.calls.length, 2);
});

test("an answer for an older link is not shown, but kept", async () => {
  const form = openForm();
  form.enter(A);
  form.enter(B);
  await form.answer(0, answer(1005));
  assert.equal(form.state, "checking");
  assert.equal(form.price, 0);
  await form.answer(1, answer(300));
  assert.equal(form.price, 300);

  form.enter(A);
  assert.equal(form.price, 1005);
  assert.equal(form.calls.length, 2);
});

test("returning to a link still being checked waits for that check", async () => {
  const form = openForm();
  form.enter(A);
  form.check.setLink(ROOM);
  form.enter(A);
  assert.equal(form.state, "checking");
  await form.answer(0, answer(1005));
  assert.equal(form.price, 1005);
  assert.equal(form.calls.length, 1);
});

test("refusals, errors and timeouts mean later, and are not repeated", async () => {
  const outcomes: [string, (form: ReturnType<typeof openForm>) => void][] = [
    ["not now", (form) => form.calls[0].resolve({ outcome: "NOT_NOW" })],
    ["no content", (form) => form.calls[0].resolve({ outcome: "CHECKED" })],
    ["error", (form) => form.calls[0].reject(new Error("502"))],
    ["timeout", () => mock.timers.tick(CHECK_TIMEOUT_MS)],
  ];
  for (const [name, finish] of outcomes) {
    const form = openForm();
    form.enter(A);
    finish(form);
    await settle();
    assert.equal(form.state, "later", name);
    assert.equal(form.calls[0].signal.aborted, name === "timeout", name);
    form.enter("");
    form.enter(A);
    assert.equal(form.state, "later", name);
    assert.equal(form.calls.length, 1, name);
  }
});

test("shows nothing when there is nothing to check", async () => {
  const form = openForm();
  form.enter(A);
  await form.answer(0, { outcome: "NOTHING_TO_CHECK" });
  assert.equal(form.state, "nothing");
});

test("a closed form neither checks nor changes", async () => {
  const waiting = openForm();
  waiting.check.setLink(A);
  waiting.check.close();
  mock.timers.tick(CHECK_TIMEOUT_MS);
  assert.equal(waiting.calls.length, 0);

  const checking = openForm();
  checking.enter(A);
  checking.check.close();
  assert.equal(checking.calls[0].signal.aborted, true);
  await checking.answer(0, answer(1005));
  checking.enter(B);
  assert.equal(checking.state, "checking");
  assert.equal(checking.price, 0);
  assert.equal(checking.calls.length, 1);
});

test("fills an empty field", async () => {
  for (const empty of [0, null]) {
    const form = openForm();
    form.type(empty);
    form.enter(A);
    await form.answer(0, answer(1005));
    assert.equal(form.price, 1005);
  }
});

test("never overwrites a price from the user or the saved option", async () => {
  const saved = openForm({}, 785);
  saved.enter(A);
  await saved.answer(0, answer(1005));
  assert.equal(saved.price, 785);

  const whileChecking = openForm();
  whileChecking.enter(A);
  whileChecking.type(7);
  await whileChecking.answer(0, answer(1005));
  assert.equal(whileChecking.price, 7);

  const incomplete = openForm();
  incomplete.enter(A);
  incomplete.type(null, true);
  await incomplete.answer(0, answer(1005));
  assert.equal(incomplete.price, null);
});

test("a typed price that equals the filled in one stays", async () => {
  const form = openForm();
  form.enter(A);
  await form.answer(0, answer(1005));
  form.type(1005);
  form.enter(B);
  assert.equal(form.price, 1005);
  await form.answer(1, answer(300));
  assert.equal(form.price, 1005);
});

test("a filled in price goes as soon as the link means another stay", async () => {
  const form = openForm();
  form.enter(A);
  await form.answer(0, answer(1005));
  form.check.setLink(B);
  assert.equal(form.price, 0, "saving now must not save the old price");
  mock.timers.tick(CHECK_DELAY_MS);
  await form.answer(1, answer());
  assert.equal(form.state, "answered");
  assert.equal(form.price, 0);

  form.enter(A);
  assert.equal(form.price, 1005);
  form.enter(ROOM);
  assert.equal(form.price, 0);
});

test("without guests the price is only used for information", async () => {
  const form = openForm();
  form.enter(`${ROOM}1${DATES}`);
  const dto = answer(785);
  dto.availability!.price!.guests = undefined;
  await form.answer(0, dto);
  assert.equal(form.state, "answered");
  form.check.usePrice();
  assert.equal(form.price, 0);
});

test("the user can ask for Airbnb's price", async () => {
  const form = openForm({}, 785);
  form.check.usePrice();
  assert.equal(form.price, 785);
  form.enter(A);
  await form.answer(0, answer(1005));
  form.check.usePrice();
  assert.equal(form.price, 1005);
  // It belongs to this stay, like one that was filled in automatically
  form.enter(B);
  assert.equal(form.price, 0);
});

test("fills in nothing while the form is being saved", async () => {
  let saving = false;
  const form = openForm({ mayFill: () => !saving });
  form.enter(A);
  saving = true;
  await form.answer(0, answer(1005));
  assert.equal(form.price, 0);
  assert.equal(form.state, "answered");
});

test("each form has its own check", async () => {
  const first = openForm();
  const second = openForm();
  first.enter(A);
  second.enter(B);
  await second.answer(0, answer(300));
  assert.equal(first.state, "checking");
  assert.equal(first.price, 0);
  assert.equal(second.price, 300);
});
