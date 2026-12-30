/**
 * Pure, testable view router for the 6-view Klipzu Web App Dashboard:
 * home | downloads | library | dj | editor | settings
 * Guarantees strictly ONE active view is ever visible AND strictly ONE nav item
 * per navigation bar is highlighted at any time (zero double-highlight bug).
 */

export const STUDIO_VIEWS = Object.freeze(["home", "downloads", "library", "dj", "editor", "settings"]);

export function normalizeView(view) {
  return STUDIO_VIEWS.includes(view) ? view : "home";
}

/**
 * Applies exclusive visibility across view elements and active state across nav buttons.
 * Works with real DOM elements or lightweight mock objects in unit tests.
 */
export function applyActiveView(viewElementsByName, navButtons, requestedView) {
  const active = normalizeView(requestedView);
  for (const name of STUDIO_VIEWS) {
    const el = viewElementsByName[name];
    if (!el) continue;
    const isCurrent = name === active;
    el.hidden = !isCurrent;
    el.classList?.toggle("active", isCurrent);
    el.classList?.toggle("is-hidden", !isCurrent);
    el.setAttribute?.("aria-hidden", String(!isCurrent));
  }
  for (const btn of navButtons || []) {
    const isCurrent = btn.dataset?.navView === active;
    btn.classList?.toggle("active", isCurrent);
    if (isCurrent) btn.setAttribute?.("aria-current", "page");
    else btn.removeAttribute?.("aria-current");
  }
  return active;
}
