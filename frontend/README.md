# Print Calculator Frontend

This is a modern Angular standalone application organised around Core, Shared, and Feature areas, with design tokens for easy theming.

## Project Structure

- **Core**: Singleton services, global layout components (Navbar, Footer), guards.
- **Shared**: Reusable dumb UI components (Buttons, Cards, Inputs). No business logic.
- **Features**: Routed product areas (Calculator, Shop, About, Admin, Checkout, and more). Each contains its own pages, components, and services.
- **Styles**: Design tokens and theming layer.

## Getting Started

1. **Install Dependencies**:

   ```bash
   npm install
   ```

2. **Run Development Server**:
   ```bash
   ng serve
   ```
   Navigate to `http://localhost:4200/`.

## Theming

The application uses CSS Variables defined in `src/styles/tokens.scss` and mapped in `src/styles/theme.scss`.

- **Change Colors**: Edit `src/styles/tokens.scss`.
- **Create New Theme**:
  1. Duplicate `src/styles/theme.scss` (e.g., `theme-dark.scss`).
  2. Override the semantic variables (e.g., `--color-bg`, `--color-text`).
  3. Load the new theme file or switch classes on the body tag.

## Preserve the existing UI in every feature

Read [AGENTS.md](AGENTS.md) and the [repository contribution workflow](../README.md#contributing-and-ai-agents-preserve-project-conventions) first. Inspect a comparable existing page and its shared controls before writing markup or SCSS.

- Reuse `app-input`, `app-select`, `app-textarea`, `app-checkbox`, `app-button`, and `app-card` from `src/app/shared/components/` when their semantics match. Inspect their actual inputs/outputs and extend generic capabilities there.
- Reuse `ui-*` primitives in `src/styles/_ui.scss` when only the markup/layout differs. Admin pages also use the existing `section-card` and `section-header` conventions.
- Use semantic tokens from `src/styles/tokens.scss` and `theme.scss`, typography utilities, and existing patterns from `_patterns.scss` and `_admin.scss`. Feature SCSS is for layout or an explained feature-specific treatment, not duplicate controls, hard-coded branding, or a second design system.
- Match the existing responsive layout, spacing, copy, and loading/empty/error/success states. Keep HTML, SCSS, and TypeScript separate; reuse feature services and typed models for API access.
- Add matching translation keys in `it`, `en`, `de`, and `fr`. Check the new feature with long text and narrow screens.

From this directory, run relevant checks:

```bash
npx tsc -p tsconfig.app.json --noEmit
npm run check:i18n
npm run check:ui-reuse
```

Exercise the affected UI and compare it with the existing reference. Add behavior tests when needed; report what was verified and any remaining limitations.

Orders and contact requests share their email history row and status styles through
`.email-log-list` in [the admin stylesheet](src/styles/_admin.scss). Each page
sets its panel layout and the breakpoint for stacking row actions.

## Asynchronous view updates

Angular 22 uses OnPush by default. Prefer signals or AsyncPipe for data displayed
in templates. Components that retain plain fields must inject ChangeDetectorRef
and call `markForCheck()` when HTTP subscriptions, FileReader callbacks or other
asynchronous callbacks update those fields, including error/loading states.
Follow the existing admin filament/QR pages and shared STL viewer. A click must
never be required to display a completed response. Regression tests should await
the scheduled view update without manually calling `detectChanges()` after the
response. Zone-based change detection alone does not mark an OnPush view dirty.

## Shared feature building blocks

See the [shared component guide](src/app/shared/components/README.md) for modal, color selection, file upload, legal consent, and form-control APIs. Reuse these in both public and admin features. Calculator global/per-file settings share `app-print-settings` within the calculator feature.

`npm run check:ui-reuse` also rejects known copies of color popups, modal shells, consent text, and print-setting styles. It catches established regression patterns; code review still needs to assess new component duplication.

## Admin lists and session statistics

Orders and contact requests use the shared `app-pagination` control with the
[paged admin API](../backend/README.md#admin-list-pagination-and-session-statistics).
The displayed totals come from the response. The orders search works across
all pages and combines with the status and type filters in the JSON request
body. Search and filter changes request page zero, and list requests supersede
earlier in-flight reads.
Refresh keeps the current page and selection when possible and recovers an
out-of-range page. On mobile, the order detail back action returns to the same
list state. Session statistics can be retried independently of the sessions list.
Print materials are shown per article in the expanded session details. A session
may contain articles with different materials.

## Adding a New Feature

1. **Create Directory**: `src/app/features/my-feature`.
2. **Create Routes**: Create `my-feature.routes.ts` exporting a `Routes` array.
3. **Register Route**: Add to `src/app/app.routes.ts` using lazy loading:
   ```typescript
   {
     path: 'my-feature',
     loadChildren: () => import('./features/my-feature/my-feature.routes').then(m => m.MY_FEATURE_ROUTES)
   }
   ```

## Public routing and missing pages

Public URLs use `/it`, `/en`, `/de`, or `/fr`. Express normalizes regional prefixes
such as `/de-CH/about` to `/de/about` with HTTP 308, preserving query parameters;
`LanguageService` applies the same language normalization during client navigation.
Unprefixed pages and unsupported languages use Italian. Keep calculator and legacy
product aliases in the same redirect so normalization reaches the final path directly.

Unknown routes render the localized `NotFoundComponent` inside the shared site layout,
preserve the requested path, and set request-local `RESPONSE_INIT.status` to 404.
The page reuses the home hero typography, semantic color tokens and `ui-button`
links. Its simple decorative SVG represents layered 404 digits and a missing
piece under a printhead; keep it hidden from assistive technology. Home, calculator
and contact links must retain the active language, including after switching locales.
Their route data uses `seoNotFound: true` and `seoRobots: 'noindex, follow'` so
`SeoService` removes canonical and hreflang links. Do not redirect missing pages to
the homepage or publish invented language alternates for them. The Express bridge
propagates the status and disables caching, as it does for shop errors.
Verify production HTTP responses with `npm run build && npm run check:seo-ssr`.

List indexable public guides in `public/sitemap-static.xml` with their canonical
URLs and reciprocal locale alternates. Express serves `robots.txt` and the two
static sitemap files with `Cache-Control: no-cache` so crawlers and proxies can
revalidate them when a deployment changes the content.

Printing service pages reuse the guides layout. Their public routes and title
keys are defined in `src/app/features/printing-services/service-pages.ts`.
Keep the service pages in the static sitemap. The homepage service cards link
to prototyping, spare parts, small batches and CAD. Manage homepage links to
the architecture service through the localized description in Progetti home.
The description link editor lets you add or edit link text and URL in the active
language. For Architettura, a new link is prefilled with the localized service
route. Save the project to publish the description. Standalone links are shown
as secondary buttons beside Contact in the carousel. Inline links stay in the text.
Service photos reuse the primary images from the corresponding home media slots.
Architecture prioritizes the main photo assigned under Media → Services. It
falls back to the main image of the active home project with slug \`architettura\`.
The page renders its text and quote links when neither photo is available.
Local development can use the homepage's public image preview references when the
local image is missing or cannot load.
The service-specific brief explains what customers should send for a quote.

## Product structured data

`SeoService` must wait for the first completed router navigation before generating
route metadata. Before that event, `router.url` is `/` even on a deep link;
rewriting metadata then would temporarily replace the SSR canonical with `/it`
during hydration. Preserve the SSR head until the actual route is available.

The Express `CommonEngine` bridge must explicitly provide the request-local
`REQUEST` token. The origin interceptor uses its path and headers to route shop
catalogue reads through `SSR_INTERNAL_API_ORIGIN`, including behind Basic Auth.
Angular SSR host validation remains enabled: deployments must set the comma-separated
`NG_ALLOWED_HOSTS` list. `docker-compose.deploy.yml` defaults it to the three known
public hosts, while the disposable E2E stack explicitly allows loopback hosts.
Verify this bridge with `npm run build && npm run check:shop-ssr`: it runs the real
production SSR bundle against a loopback catalogue fixture without
`SSR_ROUTE_ALL_API_INTERNALLY`, including concurrent locales and API failure status.

Shop HTTP responses are propagated from Angular's request-scoped `RESPONSE_INIT`
through `CommonEngine` to Express in `src/server.ts`: missing products/categories
return 404, temporary API failures return 503 with `Retry-After: 60`, and successful
loads return 200. Error responses are not cached. Do not serve loading placeholders
with HTTP 200 after a failed API request, or add `noindex` for temporary outages;
503 already tells crawlers to retry. Existing localized error messages are shown
instead of an indefinite loading state. Verify actual SSR HTTP responses, not only
the component's response metadata, when changing this behavior.

Shop category navigation uses router links so the canonical locale URLs appear
as anchors in the server-rendered catalog.

Product detail pages own a single JSON-LD script through
`ProductStructuredDataService`. It is rendered on the server and updated with
the displayed variant (unit price in CHF, SKU, material and color), localized
product content, canonical path and public gallery images. Loading, error,
non-indexable and incomplete products must not leave stale offers in the document;
the script is removed when leaving the page. Escape `<` when serializing JSON-LD
to prevent product content from closing the script tag in SSR HTML.

Active public variants are currently orderable without inventory limits, so their
availability is `InStock` (including made-to-order products). If inventory or
backorders are introduced, update this mapping alongside cart eligibility.
Do not invent GTINs, reviews, shipping costs or return policies. Verify rendered
HTML and variant changes when modifying this code; after deployment validate a
public product URL with Google's Rich Results Test.

## Material print settings

TPU 85A permits the verified 0.6 and 0.8 mm nozzles and a 0.24 mm quick layer for
every quality. Quick mode defaults to 0.6 mm and preserves a selected 0.8 mm nozzle.
The shared preset helper receives the material code; use the same resolved
preset in the form, per-file defaults and outgoing requests. Advanced and restored
per-file settings also clamp unsupported nozzles. Deploy these controls together
with the backend validation before enabling the TPU 85A database mapping.

Technical materials use exactly 0.16, 0.20 and 0.24 mm layers. Quick-mode quality
presets in `utils/print-settings-presets.ts` (`easyModePresetForQuality`) map High Definition to 0.16, Standard to 0.20
and Draft to 0.24 mm; ordinary materials retain 0.12/0.20/0.28 mm. Apply the
material-specific preset to displayed settings, each file and outgoing requests,
including after changing material without changing quality.
`QuoteEstimatorService` preserves the resolved per-file layer (then the global layer)
in multipart settings; the shared ordinary preset supplies only the missing-layer
fallback. The backend independently applies presets using the selected variant.

Advanced settings intersect the nozzle's API options with those three technical
layers. Technical materials exclude 0.2 and 0.8 mm nozzles; PLA-CF excludes 0.2 mm
even when its admin Technical flag is off. Keep per-file restoration and clamping
consistent with the selector and the
[backend compatibility validation](../backend/README.md#material-print-compatibility).

## Calculator batch requests

The calculator sends `itemCount` when creating/reusing a quote session. The backend
reserves the whole batch before resetting the old quote and returns `calculationId`.
`QuoteEstimatorService` sends that value in `X-Quote-Calculation` for each file,
processing files sequentially with `concatMap`. Keep progress, partial failures,
`Retry-After` handling and cancellation of active/queued HTTP requests intact.
The server remains responsible for quota and concurrency enforcement. See the
[backend admission contract](../backend/README.md#calculator-admission-and-slicing-capacity)
for defaults, legacy compatibility and deployment order.

Recalculating an active print quote must reuse its UUID, including after loading
a saved quote or switching between basic and advanced mode. Restore the reusable
session ID from the server response. Starting a new quote or removing the last
model from a calculator quote clears the current session and URL. Ordered and
CAD sessions retain their existing restrictions.

Switching between basic and advanced for the same quote reuses the active
calculator component and its files, preview and result. The route mode changes
the available controls. Recalculation compares the effective per-file print
settings, including presets, so switching to advanced with identical settings
does not invalidate the quote. The calculator routes opt into this behavior
through the [Angular route reuse strategy](https://angular.dev/api/router/BaseRouteReuseStrategy)
(`@angular/router` 22.2.3, verified against the installed declarations and router
tests on 2026-12-18; `node scripts/check-external-packages.mjs` passed all 46
metadata checks).

### Model uploads and previews

The calculator accepts STL, 3MF, OBJ and STEP/STP files up to the existing 200 MB upload
limit. STL previews stay local. On selection, other formats request an STL from
`POST /api/model-previews`; show the existing viewer loading/unavailable text
while waiting or on failure. Preview failures must not prevent quoting. Cancel
the pending preview when selection changes, and cache the result by the original
`File` identity and selected unit so files with identical names stay independent.

OBJ cards expose a compact shared `app-select` for file units (`mm`, `cm`, `m`,
`in`). Send `modelUnit` in both preview FormData and per-file quote settings.
Changing units invalidates that item's preview/review message, refreshes its
preview, and requires recalculation before checkout. Preserve the unit in drafts,
session restoration and recalculation signatures. Do not apply global print
settings or guessed unit conversions to this per-file value.

Keep the original file in requests and drafts. Generated preview files belong in
`previewFile`, never in `file`. Restored sessions use the stored converted STL.
Checkout reuses that stored STL through `getLineItemStlPreview` for all five
supported extensions. Do not restrict previews to original `.stl` filenames or
upload models again when opening the summary. Item headers pair the name with
the line total; the next row groups material, print time and weight. The expanded
summary uses two columns on desktop and one on mobile, with square model previews.
Both summary views place stacked quantity/color fields beside the thumbnail;
the expand icon sits beside its heading and opens the same complete summary.
Track print summary cards by their persistent item ID. Updating CAD quantity or
color returns a new session object; retaining cards avoids recreating WebGL
viewers and preserves the scroll position and 3D camera while applying colors.
See the [backend conversion contract](../backend/README.md#model-conversion-and-previews).

## Internationalization (i18n)

Translations are stored in `src/assets/i18n/`.

- `it.json` (Italian, the default and fallback locale)
- `en.json` (English)
- `de.json` (German)
- `fr.json` (French)

To add a language, create the JSON file, update the supported-language types and `LanguageService` in `src/app/core/services/language.service.ts`, and update the static translation loader. Run `npm run check:i18n` before committing.

## Admin content translation

Reuse `AdminTranslationService` and the existing localized-text backend for admin
content. `features/admin/components/admin-translate-action` supplies source language,
optional overwrite, loading/error feedback, and draft-only results for category
content/SEO and product image title/alt text. Identify each draft with its names or
translations map so switching records cancels pending results. Responses preserve
the source and edits made while translating; saving remains the owning form's job.
Populated optional fields participate even when required fields are already complete.

Filament colors use the page-header **Translate** action beside **Refresh** instead:
`POST /api/admin/filaments/translate-colors` always translates saved Italian labels,
overwrites EN/DE/FR, and persists filament and existing shop variant labels together.
Save Italian changes/new colors before running it. Keep internal color names/IDs and
hex values stable; public selectors, shop, cart and orders consume the existing locale
labels. Checkout print summaries use the session's localized labels, with filament
options by ID as a fallback.
Browser scenarios `UI-ADMIN-TRANSLATION-001/002` use simulated APIs and cover the
header action, overwrite results, failure recovery, category/image editors and mobile.

The calculator material selector preserves the configured suffix in the options
API's `label` (`CODE (technical_type_label)`). `MATERIAL_LABEL_KEYS` in the upload
form maps the existing workshop labels (including legacy spelling variants) to
`CALC.MATERIAL_LABELS` in all four catalogs. Flexible/Flessibile uses the shared
flexible translation. Unknown custom labels remain visible verbatim; add a mapping
and all locale entries when introducing another translated workshop label.
Generic Standard/Technical labels are used only when no custom suffix is supplied.

## Customer order tracking

The order page keeps `PAID` (awaiting production) separate from `IN_PRODUCTION`.
Cancelled orders replace the progress timeline with an explicit terminal status.
Orders display the Swiss Post link while `SHIPPED` if a tracking number has been
saved under Payment and documents in the admin order detail. The tracking card
shares the order summary column. The link uses the unprefixed `www.post.ch`
address and passes the language as a query parameter, following the
[Swiss Post Track & Trace form](https://www.post.ch/en/receiving-mail/track-consignments).
It opens a new tab and suppresses the referring URL. The customer instructions and attachments card
is hidden in `SHIPPED` and `COMPLETED`.
`OrderEventsService` opens one SSE subscription while the order page is visible.
`order-changed` invalidations reload the existing public order API; native
EventSource reconnection receives an initial invalidation to recover missed changes.
Healthy streams retain a 60-second recovery poll. During disconnection, polling
runs every second while checking TWINT (up to ten minutes), otherwise every ten
seconds initially and every minute after ten minutes or payment. Streams and timers
close on component destruction, hidden pages and completed/cancelled orders.
Returning to the page refreshes the order and reconnects. Backend streaming and
proxy conventions are in [the backend guide](../backend/README.md#live-order-notifications).
Request versions prevent pre-report GET responses from overwriting the mutation;
transient polling failures retain the last displayed order. Page polling never
opens or extends a backend mailbox acquisition window.

## Dev end-to-end checks

Playwright has a read-only `smoke` suite for deployed dev and a `fullstack`
suite for a disposable local stack. Its target guard accepts only
`https://dev.3d-fab.ch` or an HTTP loopback URL. Deployed dev runs select only
`e2e/smoke/`; they never submit forms or mutate server data. The route coverage
decisions and open gaps live in `e2e/coverage-manifest.ts`.
The dev hostname currently requires HTTP Basic Auth. Set `E2E_HTTP_USER` and
`E2E_HTTP_PASSWORD` locally; the Gitea job reads `DEV_BASIC_AUTH_USER` and
`DEV_BASIC_AUTH_PASSWORD` repository secrets.

Install Node 24.21.0, Docker with Compose, and Chromium once:

```bash
cd frontend
npm ci
npx playwright install chromium
```

From the repository root, `bash scripts/e2e/run.sh` builds the real SSR and
Spring images, starts a unique Compose project with PostgreSQL, ClamAV and
local SMTP capture, verifies the disposable database, seeds synthetic records,
runs the Chromium fullstack suite, saves service logs, then removes only that
run's containers and volumes. The initial image build downloads OrcaSlicer and
may take several minutes. Docker must be available to the current user. This
command chooses free loopback ports and prints their URLs in
`frontend/test-results/e2e-run.txt`. Pass `headed` to watch the full suite or
`ui-states` to run the simulated failure suite on an isolated stack.

For browser authoring against an already running isolated stack, set
`E2E_BASE_URL` to its loopback proxy and run `npm run e2e:local` for visible
Chromium, `npm run e2e:full` for headless execution, `npm run e2e:states`
for simulated failure states, or `npm run e2e:ui` for Playwright UI mode.
Mutation specs require `E2E_DISPOSABLE_STACK=1`, which the
harness sets only after checking its database identity. `npm run e2e:dev`
selects only the smoke suite; CI sets its target to the exact dev hostname.
Use `npm run e2e:typecheck`, `npm run check:e2e-routes`, and
`npm run e2e:report` for test compilation, route inventory, and the latest
HTML report. Failure traces, screenshots, video, JSON results and service logs
are ignored by Git under `frontend/test-results/` and `playwright-report/`.
Set `E2E_PROJECTS=firefox`, `webkit`, `mobile-chromium`, or `mobile-webkit`
for a manual alternate-browser run after installing that Playwright browser.
The deploy workflow runs the isolated Chromium suite before image build and
keeps the read-only dev smoke after deployment. On pull requests, the browser job waits for all preliminary checks, starts one
isolated stack, and runs the full Chromium suite followed by reduced Firefox,
WebKit and mobile selections. Set `E2E_BROWSER_MATRIX=true` and
`E2E_PROJECTS=chromium,firefox,webkit,mobile-chromium,mobile-webkit` to use the
same selection locally. The PR workflow can also be started manually.

See [the E2E guide](e2e/README.md) for fixture ownership, adding tests and
current coverage limitations. Browser tests complement backend and Angular
tests; real device TWINT handoff and hardware-specific 3D rendering still need
separate manual review.

## TWINT payment feedback

The order page uses the shared button loading state after a TWINT payment report.
It refreshes the order every second for ten minutes from the local report (or page
opening for an already reported order), then returns to the existing slower refresh.
Reads remain serial, pause in hidden tabs, resume on focus and stop on destruction.
The animation ends on confirmation or expiry; reduced motion keeps the indicator
static. This only reads order status: it does not increase backend mailbox polling.

## Service invoice administration

The existing `admin/cad-invoices` route is labelled **Invoices and services**.
Use the shared input/select/textarea/dialog components for editable free-text
service rows and metadata. Rows can be added or removed without a fixed count,
and support hourly or one-off fixed prices. The calculator session remains the
source for printed-product prices.

Group invoices by the exact customer/company and project labels. **New interim
invoice** carries only those labels into an empty form. It creates a separate
checkout; it is not an automatic deposit or remaining-balance calculation.
Customer/project labels stay internal; descriptions and the invoice name are
customer-facing. Once ordered, only administrative labels can be changed;
issued document snapshots retain their agreed name and service details.

`e2e/ui-states/service-invoices.spec.ts` exercises these interactions using an
explicitly simulated API and checks narrow-screen layout. Backend integration
and pricing tests remain responsible for persistence, amounts and paid access.

Keep the currently edited invoice ID separately from the form's optional
calculator source field. The source field stays editable: clearing it sends
`calculatorSessionId: null`; changing it sends the selected UUID. Always send
content edits to `PUT /cad-invoices/{invoiceId}` so neither action creates a
second checkout. Populate the field from the returned `calculatorSessionId`,
not the invoice ID, and retain the saved service rows. Only explicit
new/interim-invoice actions clear the editor's invoice identity.

Changing the source previews its print rows without replacing services or
attachments. Attachment operations remain bound to the invoice ID even when
its calculator source is empty or different. Re-entering a previous source ID
restores its files and prices without re-uploading them. Use one draft edit
action for services and print pricing; metadata-only editing remains available
for converted invoices. Keep action groups inside the table cell so shared
mobile labels and desktop alignment stay intact. `UI-INVOICE-009` covers
clear/save, reattachment, replacement, persistence in the editor and responsive
layout with an explicitly simulated API.

Draft deletion uses `app-dialog` and a required old-link decision. Cancel/Escape
make no request. `NEW_INVOICE` opens an empty replacement form with the reserved
ID; `REDIRECT` accepts a public site path and clears the deleted draft editor.
Keep errors in the dialog and block duplicate confirmation while saving. Issued
order snapshots remain protected. Checkout and saved calculator links follow a
deleted invoice's public redirect in the selected language with history replacement,
before mapping the response to a quote. Accept only internal paths, rejecting
protocol-relative URLs and backslashes. Browser scenarios UI-INVOICE-004/005 and
ADMIN-CAD-001/002 cover stable identity, confirmation, replacement and redirect.

### Oversized models and split consent

When slicing reports `MODEL_OUT_OF_PRINT_VOLUME`, the calculator offers explicit
consent and recalculation via `onAcceptSplitAndCalculate()`. Reuse the current
files, per-file settings and session, and send `allowSplitForOversized: true` only
after consent. The backend estimates using a virtual build volume and marks the
priced item `requiresSplitPrinting`, which triggers the configured split surcharge.
This estimates printing; it does not generate cut geometry. Failed estimates still
require manual review. Preserve the error code from both upload and session
responses so generic processing failures cannot hide the consent action.

For partial quotes, keep oversized files explicitly excluded from the total until
recalculation succeeds. Use the existing warning banner to explain the two steps:
select the split-consent checkbox, then calculate the quote again. Label these
files as requiring splitting; reserve manual-review copy for failed estimates.
Keep the checkbox label concise; the split-review card explains the surcharge
and manual-review fallback. Stack its full-width action buttons with a consistent gap.

## Pricing and filament sample pages

See [pricing and samples](../docs/pricing-and-samples.md) for the Media scopes,
publication gate, photo protocol and back-office workflow. Read-only catalogue
consumers use `CalculatorOptionsService`; session creation remains in the quote
service. Shared finish terminology lives in `filamentFinishLabelKey` in
`core/constants/colors.const.ts`, used by both the calculator and sample catalogue.
`app-image-preview` emits `loadFailed` so owners can provide a missing-photo state.
Verify production HTML with `npm run build && npm run check:guides-ssr`.
`UI-GUIDES-001`–`003` in `e2e/ui-states/guides.spec.ts` use explicit synthetic
catalogue/media responses for filters, comparison, keyboard, recovery and locales.

Public informational guides use the open typography of About/legal pages and the
shared public hero. The `ui-guide-*` primitives in `styles/_ui.scss` provide a
reading width, section dividers and spacing without card surfaces or shadows.
Keep factors and examples in semantic lists/articles, catalogue availability as
plain text, and use existing controls for filtering, comparison and previews.

## Public guide navigation

Header and footer share the three localized destinations in
`core/layout/print-guide-links.ts`, in the order Materials, Colors and finishes,
Pricing. The header uses a small disclosure labelled Printing guides, opening on mouse
hover on desktop as well as click/keyboard. A pointer bridge spans the gap to
the flyout, so entering its links does not close it. The mobile
hamburger opens that group so its choices are immediately available. Keep native
buttons for navigation disclosures and `RouterLink` anchors for destinations.
Escape restores focus to the trigger; outside clicks, leaving the disclosure by
keyboard and navigation close it. Preserve the same destinations in the footer’s
labelled group, alongside a separate information group.

`RouterLinkActive` marks the group and current links, with
`ariaCurrentWhenActive="page"` on destinations. This input and ancestor-group
behavior were verified on 2026-10-26 against the installed Angular Router 22.2.3
types and the [official API](https://angular.dev/api/router/RouterLinkActive).
No dependency was added or updated; the external package check passed 45/45.
Browser coverage is `UI-NAV-GUIDES-001`–`004` in
`e2e/ui-states/navigation-guides.spec.ts`, including four locales, navigation
without document reloads, footer grouping, keyboard controls and 320 px width.
Run Playwright suites sequentially when they share the same artifact directory.

## Interactive homepage process

The home-only redesign retains the shared layout, typography, semantic tokens
and UI controls. Its light opening uses a full-width, centered headline and
calculator action, following the quoting-first hierarchy reviewed on
[Xometry](https://www.xometry.com/). [Fictiv](https://www.fictiv.com/) and
[Protolabs Network](https://www.hubs.com/3d-printing/) were also reviewed for the
clear upload, quote and manufacturing journey. The opening uses the shared subtle grid pattern and contains no decorative
workflow illustration. Benchy renders remain within the interactive process.

The process uses the classic 3DBenchy in three states: a rough pencil draft, a smooth gray digital model and an isolated photographic illustration of a yellow FDM print. See src/assets/images/home/ATTRIBUTION.md for provenance. Existing path cards, buttons and page layout are retained.

HomeProcessComponent offers file and CAD-design paths, with explicit selection labels and keyboard navigation. A sticky diagram follows normal page scrolling without intercepting wheel or touch events. The pencil draft reveals contour by contour through an SVG mask. The quote and upload scenes use the smooth gray model. The printer starts with an empty clip and builds the yellow print from the bottom up, without a full-model ghost. During shipping, the original parcel moves from production to a house. On arrival its flaps open before the printed part rises out. Reduced motion shows complete illustrations and removes animated transitions. Scroll work is scheduled once per frame outside Angular, and listeners are removed on destruction.

The decorative quote scene follows `calculator-page.component.html`: the left
card contains the mode selector, model preview, file quantity/colour and basic
material/quality settings; the right card follows `app-price-breakdown`, the
time/material summary cards and order actions. Keep this miniature aligned with
the calculator when its layout changes. SVG marks stand in for text and controls
so the illustration stays legible at small sizes without adding interactive forms.

Through 960 px, the diagram sits above the complete scrolling story. Only the
compact diagram is sticky; every description and the final action remain in
normal page flow. Step heights come from their text and modest spacing. Never
add a mobile scroll runway, viewport-based minimum heights, hidden description
panels, or a sticky container around both diagram and text: the remaining screen
must show adjacent steps or subsequent page sections.

Both layouts retain the same numbered step buttons and timeline markers. Mobile
buttons are sized to fit six phases in one row. The animation follows the text
passing beneath the diagram in either scroll direction. The mobile story is
clipped at the diagram's bottom edge so passed text cannot reappear above it;
clipping preserves the story's layout and reverses on scroll. Numbered links and
Up/Down/Home/End keys scroll to the corresponding text. Reduced motion shows
completed illustrations. Desktop keeps its existing two-column layout and holds.
Verify all locales, both paths, narrow/short viewports and that following content
actually fills the space below the selected text.

Copy lives under HOME.JOURNEY in the four locale catalogs. The About section
matches the original homepage, without an added placeholder. The compact shop
teaser is last; the approved services and calculator call-to-action are retained.
Existing projects and media retain their API flows. The calculator and contact
links open their existing pages; the backend is unchanged.

To preview only the frontend, use Node 24 (see .nvmrc), run npm ci once in
frontend/, then npm start, and open http://localhost:4200/it.
The explanatory journey works without the backend. Live quotes, orders and
server-managed media require the existing local stack documented above.

The capability cards reuse the existing HOME_SECTION capability-prototyping, capability-custom-parts, capability-small-series and capability-cad usages. About reuses founders-gallery, including its existing variants and carousel. No media migration or upload is needed. For local frontend-only preview, home-media-preview.json contains public URL references captured from the current site in four languages; it does not copy photographs. Available local API media takes precedence. The preview references are disabled in production, where the existing live media assignments remain authoritative.

Home action arrows and path-selection marks use inline SVG with the shared
`ui-direction-icon` primitive in `src/styles/_ui.scss`. Do not use Unicode arrow
or checkmark glyphs for these icons: their appearance depends on platform fonts.
Project slides use the page's `--color-bg`, without blurred image backdrops, so
the carousel remains visually continuous with its heading and adjacent sections.

The process artwork eases toward the measured scroll fraction over 250 ms,
retargeting from its current frame on every change. Text, clipping, numbered
navigation and the progress bar follow the native reading position immediately.
Adjacent scenes start at their entering boundary; jumps across multiple phases
snap to the visible phase rather than replaying skipped scenes. Offscreen and
reduced-motion updates settle immediately. The separate artwork frame loop reads
no layout and is cancelled when switching paths or destroying the component.

On desktop, the reading line sits at one quarter of the viewport height (capped at
240 px from the top and never above the diagram). Each intermediate process
description also sticks at this line for 30% of the viewport height (180–300 px of native scroll). The artwork
advances from the unpinned track position during this hold, then the copy releases
normally. Numbered navigation targets the track start, including when its copy
is already pinned. These additional holds are disabled through 960 px.
