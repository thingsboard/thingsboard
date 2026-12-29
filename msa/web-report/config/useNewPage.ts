// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import config from 'config';

export function useNewPageForReport(): boolean {
    const value: unknown = config.get('browser.useNewPage');
    return Boolean(value) && String(value).toLowerCase() !== 'false';
}
