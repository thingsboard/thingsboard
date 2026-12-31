// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-License-Identifier: Apache-2.0
import './zone-flags';
import 'zone.js';

(window as any).global = window;

// canvas-gauges must not create gauges from the page markup: widgets create them explicitly.
(window as any).GAUGES_NO_AUTO_INIT = true;
