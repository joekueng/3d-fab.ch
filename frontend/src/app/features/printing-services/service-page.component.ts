import { Component, computed, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { map, Observable } from 'rxjs';
import { HomeProjectService } from '../../core/services/home-project.service';
import { LanguageService } from '../../core/services/language.service';
import {
  buildPublicMediaUsageScopeKey,
  PublicMediaImage,
  PublicMediaService,
} from '../../core/services/public-media.service';
import { environment } from '../../../environments/environment';
import {
  mediaAvifUrl,
  mediaFallbackUrl,
  mediaWebpUrl,
} from '../home/home-image.util';
import { withHomeMediaPreview } from '../home/home-media-preview';
import { PrintingService, SERVICE_MEDIA, SERVICE_PATHS } from './service-pages';

interface ServicePhoto {
  avifUrl: string | null;
  webpUrl: string | null;
  fallbackUrl: string;
  altText: string | null;
}

@Component({
  selector: 'app-service-page',
  imports: [RouterLink, TranslatePipe],
  templateUrl: './service-page.component.html',
  styleUrl: './service-page.component.scss',
})
export class ServicePageComponent {
  private readonly routeData = inject(ActivatedRoute).snapshot.data;
  private readonly service: PrintingService = this.routeData['service'];
  private readonly media = inject(PublicMediaService);
  private readonly source = SERVICE_MEDIA[this.service];
  private readonly failedPhotos = signal<ReadonlySet<string>>(new Set());
  private readonly loadedPhoto = toSignal(this.loadPhoto(), {
    initialValue: null,
  });

  protected readonly languageService = inject(LanguageService);
  protected readonly contentKey: string = this.routeData['contentKey'];
  protected readonly relatedServices = Object.entries(SERVICE_PATHS).filter(
    ([service]) => service !== this.service,
  );
  private readonly previewPhoto = computed(() => {
    if (environment.production) return null;
    const key =
      'projectSlug' in this.source
        ? buildPublicMediaUsageScopeKey('HOME_PROJECT', this.source.projectSlug)
        : buildPublicMediaUsageScopeKey('HOME_SECTION', this.source.usageKey);
    const preview = withHomeMediaPreview(
      {},
      this.languageService.currentLang(),
    );
    return this.pickPhoto(preview[key] ?? []);
  });
  protected readonly photo = computed(() => {
    const failed = this.failedPhotos();
    const loaded = this.loadedPhoto();
    if (loaded && !failed.has(loaded.fallbackUrl)) return loaded;
    const preview = this.previewPhoto();
    return preview && !failed.has(preview.fallbackUrl) ? preview : null;
  });

  protected hidePhoto(url: string): void {
    this.failedPhotos.update((failed) => new Set([...failed, url]));
  }

  private loadPhoto(): Observable<ServicePhoto | null> {
    const source = this.source;
    if ('projectSlug' in source) {
      return inject(HomeProjectService)
        .getProjects()
        .pipe(
          map((projects) => {
            const image =
              projects.find(({ slug }) => slug === source.projectSlug)?.image ??
              null;
            const fallbackUrl = mediaFallbackUrl(image);
            return fallbackUrl
              ? {
                  avifUrl: mediaAvifUrl(image),
                  webpUrl: mediaWebpUrl(image),
                  fallbackUrl,
                  altText: image?.altText ?? image?.title ?? null,
                }
              : null;
          }),
        );
    }

    return this.media
      .getUsageMedia('HOME_SECTION', source.usageKey)
      .pipe(map((items) => this.pickPhoto(items)));
  }

  private pickPhoto(items: readonly PublicMediaImage[]): ServicePhoto | null {
    const primary = this.media.pickPrimaryUsage(items);
    const image = primary ? this.media.toDisplayImage(primary, 'hero') : null;
    return image
      ? { ...image.source, altText: image.altText ?? image.title }
      : null;
  }
}
