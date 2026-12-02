import { PublicMediaUsageCollectionMap } from '../../core/services/public-media.service';
import {
  SERVICE_MEDIA,
  SERVICE_PATHS,
} from '../printing-services/service-pages';
import { HomeCapabilityConfig } from './home-page.types';

export const EMPTY_MEDIA_COLLECTIONS: PublicMediaUsageCollectionMap = {};

export const HOME_CAPABILITY_CONFIGS: readonly HomeCapabilityConfig[] = [
  {
    usageKey: SERVICE_MEDIA.PROTOTYPING.usageKey,
    titleKey: 'HOME.CAP_1_TITLE',
    textKey: 'HOME.CAP_1_TEXT',
    servicePath: SERVICE_PATHS.PROTOTYPING,
  },
  {
    usageKey: SERVICE_MEDIA.SPARE_PARTS.usageKey,
    titleKey: 'HOME.CAP_2_TITLE',
    textKey: 'HOME.CAP_2_TEXT',
    servicePath: SERVICE_PATHS.SPARE_PARTS,
  },
  {
    usageKey: SERVICE_MEDIA.SMALL_BATCHES.usageKey,
    titleKey: 'HOME.CAP_3_TITLE',
    textKey: 'HOME.CAP_3_TEXT',
    servicePath: SERVICE_PATHS.SMALL_BATCHES,
  },
  {
    usageKey: SERVICE_MEDIA.CAD.usageKey,
    titleKey: 'HOME.CAP_4_TITLE',
    textKey: 'HOME.CAP_4_TEXT',
    servicePath: SERVICE_PATHS.CAD,
  },
];

export const HOME_MEDIA_REQUESTS = [
  {
    usageType: 'HOME_SECTION' as const,
    usageKey: 'shop-gallery',
  },
  {
    usageType: 'HOME_SECTION' as const,
    usageKey: 'founders-gallery',
  },
  ...HOME_CAPABILITY_CONFIGS.map((config) => ({
    usageType: 'HOME_SECTION' as const,
    usageKey: config.usageKey,
  })),
] as const;
