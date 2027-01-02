import type {
  ListingCheckDto,
  OptionAvailabilityDto,
} from "../generated/models";

/**
 * Checks a listing as soon as its link is entered in a form, and fills in the website's price.
 * Knows neither Svelte nor the API client, so that the rules can be tested with a fake clock in Node.
 */

/** What the form shows about the current link. */
export type CheckState =
  | { kind: "nothing" }
  | { kind: "checking" }
  /** No answer now; the saved option is checked by the daily job */
  | { kind: "later" }
  | { kind: "answered"; availability: OptionAvailabilityDto };

export interface InstantCheckOptions {
  /** The link when the form opens. It is never checked. */
  initialLink: string;
  /** What is already known about the initial link */
  initialAvailability?: OptionAvailabilityDto;
  /** Listing, dates and guests as one key, null if the link cannot be checked. See checkTarget. */
  targetOf: (link: string) => string | null;
  check: (link: string, signal: AbortSignal) => Promise<ListingCheckDto>;
  onState: (state: CheckState) => void;
  getPrice: () => number | null | undefined;
  setPrice: (price: number) => void;
  /** False while the form is being saved: a price filled in then would be shown but not saved */
  mayFill?: () => boolean;
}

export interface InstantCheck {
  /** The state when the form opens */
  readonly initialState: CheckState;
  /** To be called with every new text of the link field */
  setLink(link: string): void;
  /**
   * To be called for every input by the user, even if the value is the same as before.
   * @param unreadable the field holds text that is not a number yet, such as "-", and therefore has no value
   */
  priceTyped(unreadable?: boolean): void;
  /** The user asks for the website's price */
  usePrice(): void;
  /** The form is gone: no more checks, and answers under way are ignored */
  close(): void;
}

export const CHECK_DELAY_MS = 800;

/** The server waits up to 10 s for its turn, then sends up to three requests of at most 15 s each. */
export const CHECK_TIMEOUT_MS = 60_000;

const NOTHING: CheckState = { kind: "nothing" };
const CHECKING: CheckState = { kind: "checking" };
const LATER: CheckState = { kind: "later" };

/** The price if it can be filled in: without guests in the link it is only the price for one. */
export function usablePrice(state: CheckState): number | null {
  const price = state.kind === "answered" ? state.availability.price : null;
  return price && (price.guests ?? 0) > 0 && price.total > 0
    ? price.total
    : null;
}

function toState({ outcome, availability }: ListingCheckDto): CheckState {
  if (outcome === "NOTHING_TO_CHECK") return NOTHING;
  return outcome === "CHECKED" && availability
    ? { kind: "answered", availability }
    : LATER;
}

export function createInstantCheck(options: InstantCheckOptions): InstantCheck {
  const { targetOf, onState, getPrice, setPrice } = options;

  // Everything seen in this form, including checks under way and failed ones, so no target is checked twice
  const states = new Map<string, CheckState>();
  const running = new Set<AbortController>();

  let link = options.initialLink;
  let target = targetOf(link);
  let state = NOTHING;
  let delay: ReturnType<typeof setTimeout> | undefined;
  let closed = false;
  // The price in the field is the website's for the current target and was not typed
  let filled = false;
  let unreadable = false;

  if (target !== null) {
    if (options.initialAvailability) {
      state = {
        kind: "answered",
        availability: options.initialAvailability,
      };
    }
    states.set(target, state);
  }
  const initialState = state;

  function fill(price: number) {
    filled = true;
    unreadable = false;
    setPrice(price);
  }

  function show(next: CheckState) {
    state = next;
    onState(next);
    const price = usablePrice(next);
    const empty = !((getPrice() ?? 0) > 0) && !unreadable;
    if (price !== null && empty && options.mayFill?.() !== false) fill(price);
  }

  async function run(checkedLink: string, checkedTarget: string) {
    states.set(checkedTarget, CHECKING);
    show(CHECKING);

    const abort = new AbortController();
    running.add(abort);
    const timeout = setTimeout(() => abort.abort(), CHECK_TIMEOUT_MS);
    let answer = LATER;
    try {
      const aborted = new Promise<never>((_, reject) =>
        abort.signal.addEventListener("abort", () =>
          reject(new Error("No answer in time"))
        )
      );
      answer = toState(
        await Promise.race([options.check(checkedLink, abort.signal), aborted])
      );
    } catch {
      // Not worth an error message: the daily job checks the saved option
    } finally {
      clearTimeout(timeout);
      running.delete(abort);
    }

    if (closed) return;
    // Kept for an older link too, in case the user returns to it
    states.set(checkedTarget, answer);
    if (checkedTarget === target) show(answer);
  }

  return {
    initialState,

    setLink(newLink) {
      if (closed || newLink === link) return;
      link = newLink;
      const newTarget = targetOf(newLink);

      if (newTarget !== target) {
        clearTimeout(delay);
        delay = undefined;
        target = newTarget;
        // Removed at once and not when the new answer arrives: saving does not wait for it, there may be
        // none, and it may have no price. The price of another stay must not be saved unnoticed.
        if (filled) {
          filled = false;
          setPrice(0);
        }
        const known = target === null ? NOTHING : states.get(target);
        show(known ?? NOTHING);
        if (known) return;
      } else if (delay === undefined) {
        // Only something irrelevant changed, such as a tracking parameter
        return;
      }

      const next = target;
      if (next === null) return;
      clearTimeout(delay);
      delay = setTimeout(() => {
        delay = undefined;
        void run(newLink.trim(), next);
      }, CHECK_DELAY_MS);
    },

    priceTyped(isUnreadable = false) {
      filled = false;
      unreadable = isUnreadable;
    },

    usePrice() {
      const price = usablePrice(state);
      // Counts as filled in, not as typed: it belongs to this stay and is just as wrong for another one
      if (price !== null) fill(price);
    },

    close() {
      closed = true;
      clearTimeout(delay);
      running.forEach((abort) => abort.abort());
    },
  };
}
