// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
export const lruGet = <V>(cache: Map<string, V>, key: string): V | undefined => {
  const value = cache.get(key);
  if (value !== undefined) {
    cache.delete(key);
    cache.set(key, value);
  }
  return value;
};

export const lruSet = <V>(cache: Map<string, V>, key: string, value: V, maxSize: number) => {
  cache.set(key, value);
  if (cache.size > maxSize) {
    cache.delete(cache.keys().next().value);
  }
};
