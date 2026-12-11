// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
import L from 'leaflet';

export const MARKER_CULLING_THRESHOLD = 200;

export const MARKER_CULLING_MARGIN = 0.5;

export const isMarkerCullingActive = (clustering: boolean, markersCount: number,
                                      threshold = MARKER_CULLING_THRESHOLD): boolean =>
  !clustering && markersCount > threshold;

export const MARKER_MOUNT_CHUNK_SIZE = 100;

export const MARKER_MOUNT_FRAME_BUDGET_MS = 12;

export const isMarkerCullingMapAlive = (map: L.Map): boolean =>
  !!map && !!(map as any)._loaded && !!(map as any)._mapPane;

export const markerCullingBounds = (map: L.Map, margin = MARKER_CULLING_MARGIN): L.LatLngBounds | null => {
  if (!isMarkerCullingMapAlive(map)) {
    return null;
  }
  return map.getBounds().pad(margin);
};

export const shouldMountMarker = (cullingActive: boolean,
                                  bounds: L.LatLngBounds | null,
                                  latLng: L.LatLng | null,
                                  pinned: boolean): boolean =>
  !cullingActive || pinned || !bounds || !latLng || bounds.contains(latLng);
