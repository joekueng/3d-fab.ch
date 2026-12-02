import { Routes } from '@angular/router';

export const SERVICE_PATHS = {
  PROTOTYPING: 'services/prototyping',
  SPARE_PARTS: 'services/spare-parts',
  SMALL_BATCHES: 'services/small-batches',
  CAD: 'services/cad',
  ARCHITECTURE: 'services/architecture',
} as const;

export const PRINTING_SERVICE_ROUTES: Routes = Object.entries(SERVICE_PATHS).map(
  ([service, path]) => ({
    path,
    loadComponent: () =>
      import('./service-page.component').then((m) => m.ServicePageComponent),
    data: {
      contentKey: `PRINTING_SERVICES.${service}`,
      seoTitleKey: `PRINTING_SERVICES.${service}.TITLE`,
      seoDescriptionKey: `PRINTING_SERVICES.${service}.INTRO`,
    },
  }),
);
