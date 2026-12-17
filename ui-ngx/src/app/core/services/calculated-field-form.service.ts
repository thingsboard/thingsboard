// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
import { DestroyRef, inject, Injectable } from '@angular/core';
import { AbstractControl, FormBuilder, FormGroup, ValidationErrors, ValidatorFn, Validators } from '@angular/forms';
import { filter, map, pairwise, switchMap } from 'rxjs/operators';
import { EMPTY, Observable } from 'rxjs';
import {
  CalculatedField,
  CalculatedFieldConfiguration,
  CalculatedFieldEventArguments,
  calculatedFieldSingleEntityOwnerTypes,
  CalculatedFieldType,
  OutputStrategyType
} from '@shared/models/calculated-field.models';
import { isDefined } from '@core/utils';
import { CalculatedFieldsService } from '@core/http/calculated-fields.service';
import { CalculatedFieldsTableEntity } from '@home/components/calculated-fields/calculated-fields-table-config';
import { AlarmRule, areAlarmRuleArgumentsValid } from '@shared/models/alarm-rule.models';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { getTimezoneInfo } from '@shared/models/time/time.models';
import { EntityService } from '@core/http/entity.service';
import { EntityId } from '@shared/models/id/entity-id';
import { EntityType } from '@shared/models/entity-type.models';

@Injectable({ providedIn: 'root' })
export class CalculatedFieldFormService {
  private fb = inject(FormBuilder);
  private calculatedFieldsService = inject(CalculatedFieldsService);
  private entityService = inject(EntityService);

  buildForm(): FormGroup {
    return this.fb.group({
      name: ['', [Validators.required, Validators.maxLength(255)]],
      entityId: [null, Validators.required],
      type: [CalculatedFieldType.SIMPLE],
      debugSettings: [],
      configuration: this.fb.control<CalculatedFieldConfiguration>({} as CalculatedFieldConfiguration),
    });
  }

  buildAlarmRuleForm(): FormGroup {
    return this.fb.group({
      name: ['', [Validators.required, Validators.maxLength(255)]],
      entityId: [null, Validators.required],
      type: [CalculatedFieldType.ALARM],
      debugSettings: [],
      configuration: this.fb.group({
        type: [CalculatedFieldType.ALARM],
        arguments: this.fb.control({}, Validators.required),
        propagate: [false],
        propagateToOwner: [false],
        propagateToOwnerHierarchy: [false],
        propagateToTenant: [false],
        propagateRelationTypes: [null],
        createRules: [null, Validators.required],
        clearRule: [null],
      }, {validators: this.alarmRulesArgumentsValidator()}),
    });
  }

  private alarmRulesArgumentsValidator(): ValidatorFn {
    return (configuration: AbstractControl): ValidationErrors | null => {
      const args = configuration.get('arguments').value;
      const createRulesControl = configuration.get('createRules');
      const clearRuleControl = configuration.get('clearRule');
      const rules: AlarmRule[] = [];
      if (createRulesControl.enabled) {
        rules.push(...Object.values<AlarmRule>(createRulesControl.value ?? {}));
      }
      if (clearRuleControl.enabled) {
        rules.push(clearRuleControl.value);
      }
      return rules.every(rule => areAlarmRuleArgumentsValid(rule, args)) ? null : {alarmRuleArguments: {valid: false}};
    };
  }

  setupTypeChange(form: FormGroup, destroyRef: DestroyRef, isEditActive?: () => boolean): void {
    form.get('type').valueChanges.pipe(
      pairwise(),
      takeUntilDestroyed(destroyRef)
    ).subscribe(([prevType, nextType]) => {
      const shouldCheck = isEditActive ? isEditActive() : true;
      if (shouldCheck && prevType !== nextType) {
        if (![CalculatedFieldType.SIMPLE, CalculatedFieldType.SCRIPT].includes(prevType) ||
          ![CalculatedFieldType.SIMPLE, CalculatedFieldType.SCRIPT].includes(nextType)) {
          form.get('configuration').setValue({} as CalculatedFieldConfiguration, { emitEvent: false });
        }
      }
    });
  }

  prepareConfig(configuration: CalculatedFieldConfiguration): CalculatedFieldConfiguration {
    const config = configuration || ({} as CalculatedFieldConfiguration);
    if (config.type !== CalculatedFieldType.ALARM) {
      if (isDefined(config?.output) && !config?.output?.strategy) {
        config.output.strategy = { type: OutputStrategyType.RULE_CHAIN };
      }
      if (config.type === CalculatedFieldType.ENTITY_AGGREGATION && config.interval) {
        config.interval.tz = getTimezoneInfo(config.interval.tz, undefined, true)?.id;
      }
    }
    return config;
  }

  testScript(
    calculatedFieldId: string,
    formValue: CalculatedField,
    testDialogFn: (calculatedField: CalculatedFieldsTableEntity, argumentsObj?: CalculatedFieldEventArguments, openCalculatedFieldEdit?: boolean, expression?: string) => Observable<string>,
    destroyRef: DestroyRef,
    expression?: string,
  ): Observable<string> {
    if (calculatedFieldId) {
      return this.calculatedFieldsService.getLatestCalculatedFieldDebugEvent(calculatedFieldId, {ignoreLoading: true})
        .pipe(
          switchMap(event => {
            let args = null;
            if (event?.arguments) {
              try {
                args = JSON.parse(event.arguments);
              } catch (e) {}
            }
            return testDialogFn(formValue, args, false, expression);
          }),
          takeUntilDestroyed(destroyRef)
        );
    }
    return testDialogFn(formValue, null, false, expression);
  }

  /**
   * Emits the owner (customer or tenant) of an entity that holds its own calculated fields;
   * completes without emitting for profiles and other entity types.
   */
  resolveOwnerId(entityId: EntityId): Observable<EntityId> {
    const entityType = entityId?.entityType as EntityType;
    if (!calculatedFieldSingleEntityOwnerTypes.includes(entityType)) {
      return EMPTY;
    }
    return this.entityService.getEntity(entityType, entityId.id, { ignoreLoading: true, ignoreErrors: true }).pipe(
      map(entity => entity?.ownerId),
      filter(ownerId => !!ownerId)
    );
  }
}
