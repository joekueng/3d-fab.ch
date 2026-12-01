import { Routes } from '@angular/router';
import { PRINT_SERVICE_AREAS } from './print-service-areas';

export const LOCAL_PRINTING_ROUTES: Routes = PRINT_SERVICE_AREAS.map((area) => ({
  path: area.slug,
  loadComponent: () =>
    import('./local-printing-page.component').then(
      (m) => m.LocalPrintingPageComponent,
    ),
  data: {
    area,
    seoTitleKey: `${area.translationKey}.SEO_TITLE`,
    seoDescriptionKey: `${area.translationKey}.SEO_DESCRIPTION`,
  },
}));
