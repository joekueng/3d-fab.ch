import { PublicMediaDisplayImage } from '../../core/services/public-media.service';
import { HomeProject } from '../../core/services/home-project.service';

export type HomeCapabilityUsageKey =
  | 'capability-prototyping'
  | 'capability-custom-parts'
  | 'capability-small-series'
  | 'capability-cad';

export interface HomeCapabilityConfig {
  usageKey: HomeCapabilityUsageKey;
  titleKey: string;
  textKey: string;
  servicePath: string;
}

export interface HomeCapabilityCard extends HomeCapabilityConfig {
  image: PublicMediaDisplayImage | null;
}

export interface HomeProjectSlide extends HomeProject {
  descriptionHtml: string;
  actions: { href: string; label: string }[];
}
