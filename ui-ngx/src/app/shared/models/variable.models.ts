// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { BaseData } from '@shared/models/base-data';
import { TenantId } from '@shared/models/id/tenant-id';
import { VariableId } from '@shared/models/id/variable-id';

export interface Variable extends Omit<BaseData<VariableId>, 'label'> {
  tenantId?: TenantId;
  name: string;
  value: string;
  description?: string;
}

export type VariableValues = {[name: string]: string};

export const VARIABLE_NAME_MAX_LENGTH = 255;
export const VARIABLE_VALUE_MAX_LENGTH = 10000;
export const VARIABLE_DESCRIPTION_MAX_LENGTH = 1024;
/** Mirrors VariableController.MAX_NAMES_PER_REQUEST. */
export const VARIABLE_VALUES_MAX_NAMES = 100;

// The name grammar, defined once here and once in VariablePlaceholders.java: a lowercase latin letter, then lowercase
// latin letters, digits, '.', '_' or '-'.
const VARIABLE_NAME_FIRST_CHAR = '[a-z]';
const VARIABLE_NAME_NEXT_CHAR = '[a-z0-9._-]';

export const VARIABLE_NAME_PATTERN =
  new RegExp(`^${VARIABLE_NAME_FIRST_CHAR}${VARIABLE_NAME_NEXT_CHAR}{0,${VARIABLE_NAME_MAX_LENGTH - 1}}$`);

const VARIABLE_PLACEHOLDER_SOURCE = `\\$\\{tbvar:(${VARIABLE_NAME_FIRST_CHAR}${VARIABLE_NAME_NEXT_CHAR}*)\\}`;
const VARIABLE_PLACEHOLDER_TEST = new RegExp(VARIABLE_PLACEHOLDER_SOURCE);

export const variablePlaceholder = (name: string): string => '${tbvar:' + name + '}';

export const hasVariablePlaceholder = (value: string): boolean =>
  typeof value === 'string' && value.includes('${tbvar:') && VARIABLE_PLACEHOLDER_TEST.test(value);

const isPlainObject = (value: any): boolean => {
  if (value === null || typeof value !== 'object') {
    return false;
  }
  const proto = Object.getPrototypeOf(value);
  return proto === Object.prototype || proto === null;
};

/**
 * Collects names of all ${tbvar:name} placeholders found in string values of the given object (recursively).
 */
export const collectVariableNames = (obj: any, names: Set<string> = new Set<string>()): Set<string> => {
  if (typeof obj === 'string') {
    if (hasVariablePlaceholder(obj)) {
      const regex = new RegExp(VARIABLE_PLACEHOLDER_SOURCE, 'g');
      let match: RegExpExecArray;
      while ((match = regex.exec(obj)) !== null) {
        names.add(match[1]);
      }
    }
  } else if (Array.isArray(obj)) {
    obj.forEach(item => collectVariableNames(item, names));
  } else if (isPlainObject(obj)) {
    Object.keys(obj).forEach(key => collectVariableNames(obj[key], names));
  }
  return names;
};

export interface ResolvedVariables<T> {
  result: T;
  unknownNames: Set<string>;
}

const resolveValue = (value: any, values: VariableValues, unknownNames: Set<string>): any => {
  if (typeof value === 'string') {
    if (!hasVariablePlaceholder(value)) {
      return value;
    }
    return value.replace(new RegExp(VARIABLE_PLACEHOLDER_SOURCE, 'g'), (placeholder: string, name: string) => {
      if (values && Object.prototype.hasOwnProperty.call(values, name) && typeof values[name] === 'string') {
        return values[name];
      }
      unknownNames.add(name);
      return placeholder;
    });
  } else if (Array.isArray(value)) {
    let copy: any[] = null;
    for (let i = 0; i < value.length; i++) {
      const resolved = resolveValue(value[i], values, unknownNames);
      if (resolved !== value[i]) {
        if (!copy) {
          copy = value.slice();
        }
        copy[i] = resolved;
      }
    }
    return copy || value;
  } else if (isPlainObject(value)) {
    let copy: {[key: string]: any} = null;
    for (const key of Object.keys(value)) {
      const resolved = resolveValue(value[key], values, unknownNames);
      if (resolved !== value[key]) {
        if (!copy) {
          copy = {...value};
        }
        copy[key] = resolved;
      }
    }
    return copy || value;
  }
  return value;
};

/**
 * Replaces ${tbvar:name} placeholders in all string values of the given object (recursively) with known values.
 * Unknown names are left as-is and reported in unknownNames.
 * The source object is never mutated: every object/array on a path to a replaced string is copied
 * (copy-on-write), untouched branches are shared, and if nothing was replaced the source object itself is returned.
 */
export const resolveVariables = <T>(obj: T, values: VariableValues): ResolvedVariables<T> => {
  const unknownNames = new Set<string>();
  const result = resolveValue(obj, values, unknownNames);
  return {result, unknownNames};
};
