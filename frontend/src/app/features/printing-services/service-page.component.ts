import { Component, inject } from '@angular/core';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { LanguageService } from '../../core/services/language.service';
import { SERVICE_PATHS } from './service-pages';

@Component({
  selector: 'app-service-page',
  imports: [RouterLink, TranslatePipe],
  templateUrl: './service-page.component.html',
})
export class ServicePageComponent {
  protected readonly languageService = inject(LanguageService);
  protected readonly contentKey: string =
    inject(ActivatedRoute).snapshot.data['contentKey'];
  protected readonly relatedServices = Object.entries(SERVICE_PATHS).filter(
    ([service]) => `PRINTING_SERVICES.${service}` !== this.contentKey,
  );
}
