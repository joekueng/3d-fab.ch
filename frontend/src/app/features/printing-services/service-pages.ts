import { Routes } from '@angular/router';

export const SERVICE_PATHS = {
  PROTOTYPING: 'services/prototyping',
  SPARE_PARTS: 'services/spare-parts',
  SMALL_BATCHES: 'services/small-batches',
  CAD: 'services/cad',
  ARCHITECTURE: 'services/architecture',
} as const;

export type PrintingService = keyof typeof SERVICE_PATHS;

export const ARCHITECTURE_PAGE_MEDIA = {
  usageType: 'SERVICE_PAGE',
  usageKey: 'architecture',
} as const;

export const SERVICE_MEDIA = {
  PROTOTYPING: { usageKey: 'capability-prototyping' },
  SPARE_PARTS: { usageKey: 'capability-custom-parts' },
  SMALL_BATCHES: { usageKey: 'capability-small-series' },
  CAD: { usageKey: 'capability-cad' },
  ARCHITECTURE: { projectSlug: 'architettura' },
} as const satisfies Record<
  PrintingService,
  { usageKey: string } | { projectSlug: string }
>;

export const PRINTING_SERVICE_ROUTES: Routes = Object.entries(
  SERVICE_PATHS,
).map(([service, path]) => ({
  path,
  loadComponent: () =>
    import('./service-page.component').then((m) => m.ServicePageComponent),
  data: {
    service,
    contentKey: `PRINTING_SERVICES.${service}`,
    seoTitleKey: `PRINTING_SERVICES.${service}.TITLE`,
    seoDescriptionKey: `PRINTING_SERVICES.${service}.INTRO`,
  },
}));
