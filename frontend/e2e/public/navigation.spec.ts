import { expect, test } from '@playwright/test';
import { openNavigation } from '../navigation';

const locales = ['it', 'en', 'de', 'fr'] as const;

for (const locale of locales) {
  test(`PUBLIC-001: ${locale} navigation, language switch, and legal links`, async ({ page }) => {
    await page.goto(`/${locale}/contact`);
    await openNavigation(page);
    await expect(page.locator('header.navbar nav a[href="/' + locale + '/contact"]')).toBeVisible();
    await page.locator('header.navbar nav a[href="/' + locale + '/contact"]').click();
    await expect(page.locator('header.navbar nav')).not.toHaveClass(/\bopen\b/);

    const privacy = page.locator('footer a[href="/' + locale + '/privacy"]');
    await privacy.click();
    await expect(page).toHaveURL(new RegExp(`/${locale}/privacy/?$`));
    await expect(page.locator('.legal-page h1')).toBeVisible();

    await page.goto(`/${locale}/privacy?source=e2e#privacy`);
    await page.waitForLoadState('networkidle');

    const switcher = page.locator('header select.lang-switch');
    await switcher.selectOption(locale === 'it' ? 'en' : 'it');
    const nextLocale = locale === 'it' ? 'en' : 'it';
    await expect(page).toHaveURL(new RegExp(`/${nextLocale}/privacy\\?source=e2e#privacy$`));
    await expect(page.locator('.legal-page h1')).toBeVisible();
    await page.reload();
    await expect(page).toHaveURL(new RegExp(`/${nextLocale}/privacy\\?source=e2e#privacy$`));
  });
}

test('PUBLIC-002: static public pages fit a narrow viewport', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  for (const route of ['/it', '/de/about', '/fr/materials', '/en/contact']) {
    await page.goto(route);
    await expect(page.locator('h1').first()).toBeVisible();
    const overflow = await page.evaluate(() =>
      document.documentElement.scrollWidth > window.innerWidth + 2,
    );
    expect(overflow, `${route} has horizontal overflow`).toBe(false);
  }
});

test('PUBLIC-003: contact form validates required fields without submitting', async ({ page }) => {
  await page.goto('/en/contact');
  const form = page.locator('app-contact-form form');
  await expect(form).toBeVisible();
  const submit = form.locator('button[type="submit"]');
  await expect(submit).toBeDisabled();

  await form.locator('app-input[formcontrolname="email"] input').fill('invalid');
  await form.locator('app-input[formcontrolname="name"] input').fill('Browser Test');
  await expect(submit).toBeDisabled();
  await form.locator('app-input[formcontrolname="email"] input').fill('browser@example.test');
  await expect(submit).toBeDisabled();

  const privacy = form.locator('a[href="/en/privacy"]').first();
  await expect(privacy).toBeVisible();
  await expect(privacy).toHaveAttribute('target', '_blank');
});

test('PUBLIC-005: the hero jump moves keyboard focus into the process section', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await page.goto('/it');
  await expect(page.locator('.site-intro')).toHaveCount(0);
  await page.locator('a[href="/it#home-process"]').press('Enter');
  await expect(page.locator('#process-title')).toBeFocused();
  await page.keyboard.press('Tab');
  await expect(page.locator('#home-process .path-picker button').first()).toBeFocused();
});

test('PUBLIC-006: service area links open localized pages and fit a narrow viewport', async ({ page }) => {
  await page.setViewportSize({ width: 320, height: 700 });
  await page.goto('/it/3d-printing/ticino');
  const footer = page.locator('footer nav[aria-labelledby="footer-service-areas-title"]');
  await expect(page.getByRole('heading', { name: 'Consegna a Bellinzona e in Ticino' })).toBeVisible();
  await expect(footer.getByRole('link', { name: 'Ticino' })).toHaveAttribute('aria-current', 'page');

  await footer.getByRole('link', { name: 'Zurigo' }).click();
  await expect(page.getByRole('heading', { name: 'Stampa 3D per Zurigo', level: 1 })).toBeVisible();
  await page.locator('header select.lang-switch').selectOption('de');
  await expect(page).toHaveURL(/\/de\/3d-printing\/zurich$/);
  await expect(page.getByRole('heading', { name: '3D-Druck für Zürich', level: 1 })).toBeVisible();
  await expect(page).toHaveTitle('3D-Druck für Zürich mit Lieferung | 3D Fab');
  await expect(page.locator('main a[href="/de/calculator/basic"]')).toBeVisible();
  await expect(page.locator('main a[href="/de/contact?requestType=consult"]')).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(320);

  await footer.getByRole('link', { name: 'Biel/Bienne' }).click();
  await expect(page.getByRole('heading', { name: 'Unsere Adresse in Nidau' })).toBeVisible();
});
