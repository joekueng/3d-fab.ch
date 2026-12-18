import { Component, inject } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import {
  ActivatedRoute,
  provideRouter,
  RouteReuseStrategy,
} from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { CalculatorRouteReuseStrategy } from './calculator-route-reuse.strategy';
import { CALCULATOR_ROUTES } from './calculator.routes';

@Component({ template: '' })
class CalculatorRouteStub {
  readonly route = inject(ActivatedRoute);
}

describe('CalculatorRouteReuseStrategy', () => {
  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideRouter([
          {
            path: 'calculator',
            children: CALCULATOR_ROUTES.filter(
              (route) => route.data?.['reuseCalculatorMode'],
            ).map((route) => ({ ...route, component: CalculatorRouteStub })),
          },
        ]),
        { provide: RouteReuseStrategy, useClass: CalculatorRouteReuseStrategy },
      ],
    });
  });

  it('keeps the calculator instance and updates route mode for the same session', async () => {
    const harness = await RouterTestingHarness.create();
    const basic = await harness.navigateByUrl(
      '/calculator/basic?session=first',
      CalculatorRouteStub,
    );
    const sessionChanges = jasmine.createSpy('sessionChanges');
    basic.route.queryParams.subscribe(sessionChanges);
    const advanced = await harness.navigateByUrl(
      '/calculator/advanced?session=first',
      CalculatorRouteStub,
    );

    expect(advanced).toBe(basic);
    expect(advanced.route.snapshot.data['mode']).toBe('advanced');
    expect(sessionChanges).toHaveBeenCalledTimes(1);

    const other = await harness.navigateByUrl(
      '/calculator/basic?session=second',
      CalculatorRouteStub,
    );
    expect(other).not.toBe(advanced);
  });
});
