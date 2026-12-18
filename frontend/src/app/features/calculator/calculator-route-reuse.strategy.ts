import { Injectable } from '@angular/core';
import {
  ActivatedRouteSnapshot,
  BaseRouteReuseStrategy,
} from '@angular/router';

@Injectable()
export class CalculatorRouteReuseStrategy extends BaseRouteReuseStrategy {
  override shouldReuseRoute(
    future: ActivatedRouteSnapshot,
    current: ActivatedRouteSnapshot,
  ): boolean {
    return (
      super.shouldReuseRoute(future, current) ||
      (future.routeConfig?.data?.['reuseCalculatorMode'] === true &&
        current.routeConfig?.data?.['reuseCalculatorMode'] === true &&
        future.routeConfig.component === current.routeConfig.component &&
        future.parent?.routeConfig === current.parent?.routeConfig &&
        future.queryParamMap.get('session') ===
          current.queryParamMap.get('session'))
    );
  }
}
