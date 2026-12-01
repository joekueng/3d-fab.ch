import { Component, inject, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { LanguageService } from '../../core/services/language.service';
import { PRINT_SERVICE_AREAS } from './print-service-areas';

@Component({
  selector: 'app-local-printing-page',
  imports: [RouterLink, TranslatePipe],
  templateUrl: './local-printing-page.component.html',
  styleUrl: './local-printing-page.component.scss',
})
export class LocalPrintingPageComponent {
  readonly area = input.required<(typeof PRINT_SERVICE_AREAS)[number]>();
  readonly languageService = inject(LanguageService);
}
