// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
/// <reference types="leaflet.markercluster" />
import * as L from 'leaflet';

declare module 'leaflet' {
  interface MarkerClusterGroupOptions {
    clusterLabel?: (cluster: MarkerCluster) => string;
  }
}

export declare const MarkerClusterGroup: typeof L.MarkerClusterGroup;
export declare const MarkerCluster: typeof L.MarkerCluster;
