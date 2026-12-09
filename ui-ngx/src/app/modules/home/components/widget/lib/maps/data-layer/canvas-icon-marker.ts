// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
import L from 'leaflet';
import { FormattedData } from '@shared/models/widget.models';
import { TbMapDatasource } from '@shared/models/widget/maps/map.models';

export interface TbCanvasIconMarkerOptions extends L.CircleMarkerOptions {
  icon: L.Icon | L.DivIcon;
  tbMarkerData?: FormattedData<TbMapDatasource>;
}

interface CanvasMarkerImage {
  image: HTMLImageElement;
  loaded: boolean;
  waiting: Set<TbCanvasIconMarker>;
}

const CANVAS_MARKER_IMAGE_CACHE_SIZE = 256;

const SVG_BASE64_DATA_URI_PREFIX = 'data:image/svg+xml;base64,';

const canvasMarkerImages = new Map<string, CanvasMarkerImage>();

const svgAttribute = (tag: string, name: string): string | null => {
  const match = new RegExp(`\\s${name}\\s*=\\s*["']([^"']*)["']`, 'i').exec(tag);
  return match ? match[1] : null;
};

const isAbsoluteSvgLength = (value: string | null): boolean => !!value && /^\s*[\d.]+(px)?\s*$/i.test(value);

const withIntrinsicSvgSize = (url: string): string => {
  if (!url.startsWith(SVG_BASE64_DATA_URI_PREFIX)) {
    return url;
  }
  let svg: string;
  try {
    svg = atob(url.substring(SVG_BASE64_DATA_URI_PREFIX.length));
  } catch {
    return url;
  }
  const match = /<svg\b[^>]*>/i.exec(svg);
  if (!match) {
    return url;
  }
  const tag = match[0];
  if (isAbsoluteSvgLength(svgAttribute(tag, 'width')) && isAbsoluteSvgLength(svgAttribute(tag, 'height'))) {
    return url;
  }
  const viewBox = (svgAttribute(tag, 'viewBox') ?? '').trim().split(/[\s,]+/).map(Number);
  if (viewBox.length !== 4 || !(viewBox[2] > 0) || !(viewBox[3] > 0)) {
    return url;
  }
  const sizedTag = tag.replace(/\s(width|height)\s*=\s*["'][^"']*["']/gi, '')
    .replace(/^<svg\b/i, `<svg width="${viewBox[2]}" height="${viewBox[3]}"`);
  try {
    return SVG_BASE64_DATA_URI_PREFIX + btoa(svg.substring(0, match.index) + sizedTag + svg.substring(match.index + tag.length));
  } catch {
    return url;
  }
};

const canvasMarkerImage = (url: string): CanvasMarkerImage => {
  let entry = canvasMarkerImages.get(url);
  if (entry) {
    canvasMarkerImages.delete(url);
    canvasMarkerImages.set(url, entry);
    return entry;
  }
  const image = new Image();
  const created: CanvasMarkerImage = {image, loaded: false, waiting: new Set()};
  const settled = (loaded: boolean) => {
    created.loaded = loaded;
    const waiting = Array.from(created.waiting);
    created.waiting.clear();
    if (loaded) {
      waiting.forEach(marker => marker.redraw());
    }
  };
  image.onload = () => settled(true);
  image.onerror = () => settled(false);
  image.src = withIntrinsicSvgSize(url);
  canvasMarkerImages.set(url, created);
  if (canvasMarkerImages.size > CANVAS_MARKER_IMAGE_CACHE_SIZE) {
    canvasMarkerImages.delete(canvasMarkerImages.keys().next().value);
  }
  entry = created;
  return entry;
};

const toPoint = (value: L.PointExpression | undefined, fallback: L.Point): L.Point =>
  value ? L.point(value) : fallback;

export class TbCanvasIconMarker extends L.CircleMarker {

  declare options: TbCanvasIconMarkerOptions;
  declare _latlng: L.LatLng;
  declare _point: L.Point;
  declare _pxBounds: L.Bounds;
  declare _renderer: TbMarkersCanvasRenderer;

  private imageEntry: CanvasMarkerImage;
  private iconSize: L.Point;
  private iconAnchor: L.Point;

  constructor(latlng: L.LatLngExpression, options: TbCanvasIconMarkerOptions) {
    super(latlng, options);
    this.applyIcon(options.icon);
  }

  public setIcon(icon: L.Icon | L.DivIcon): this {
    this.options.icon = icon;
    this.applyIcon(icon);
    if (this._map) {
      this.redraw();
    }
    return this;
  }

  public getIcon(): L.Icon | L.DivIcon {
    return this.options.icon;
  }

  public onRemove(map: L.Map): this {
    this.imageEntry?.waiting.delete(this);
    return super.onRemove(map);
  }

  _project() {
    this._point = this._map.latLngToLayerPoint(this._latlng);
    this._updateBounds();
  }

  _updateBounds() {
    const min = this._point.subtract(this.iconAnchor);
    this._pxBounds = L.bounds(min, min.add(this.iconSize));
  }

  _empty(): boolean {
    return !this._renderer._bounds || !this._renderer._bounds.intersects(this._pxBounds);
  }

  _updatePath() {
    const renderer = this._renderer;
    if (!renderer._drawing || !this.imageEntry || this._empty()) {
      return;
    }
    const entry = this.imageEntry;
    if (!entry.loaded) {
      if (entry.image.complete && entry.image.naturalWidth > 0) {
        entry.loaded = true;
      } else {
        entry.waiting.add(this);
        return;
      }
    }
    const min = this._pxBounds.min;
    try {
      renderer._ctx.drawImage(entry.image, min.x, min.y, this.iconSize.x, this.iconSize.y);
    } catch {
      return;
    }
  }

  _containsPoint(p: L.Point): boolean {
    return this.iconSize.x > 0 && this.iconSize.y > 0 && !!this._pxBounds && this._pxBounds.contains(p);
  }

  _getPopupAnchor(): L.PointExpression {
    return this.options.icon.options.popupAnchor || [0, 0];
  }

  _getTooltipAnchor(): L.PointExpression {
    return this.options.icon.options.tooltipAnchor || [0, 0];
  }

  private applyIcon(icon: L.Icon | L.DivIcon) {
    const iconOptions = icon.options;
    this.iconSize = toPoint(iconOptions.iconSize, L.point(0, 0));
    this.iconAnchor = toPoint(iconOptions.iconAnchor, this.iconSize.divideBy(2));
    this.imageEntry?.waiting.delete(this);
    const url = icon instanceof L.DivIcon ? null : (iconOptions as L.IconOptions).iconUrl;
    this.imageEntry = url ? canvasMarkerImage(url) : null;
  }
}

interface CanvasDrawOrder {
  layer: TbCanvasIconMarker;
  prev: CanvasDrawOrder;
  next: CanvasDrawOrder;
}

const drawOrderY = (order: CanvasDrawOrder): number => order.layer._point?.y ?? 0;

export class TbMarkersCanvasRenderer extends L.Canvas {

  declare _container: HTMLCanvasElement;
  declare _ctx: CanvasRenderingContext2D;
  declare _bounds: L.Bounds;
  declare _drawing: boolean;
  declare _drawFirst: CanvasDrawOrder;
  declare _drawLast: CanvasDrawOrder;
  declare _hoveredLayer: TbCanvasIconMarker;
  declare _mouseHoverThrottled: boolean;

  private pointerActive = false;
  private pointerContainer: HTMLElement;
  private lastPointer: PointerEvent;

  private readonly onPointer = (e: PointerEvent) => {
    this.lastPointer = e;
    this.updatePointerTarget(e);
  };

  private readonly onPointerLeave = () => {
    this.lastPointer = null;
  };

  public onAdd(map: L.Map): this {
    super.onAdd(map);
    this._container.style.pointerEvents = 'none';
    this.pointerActive = false;
    this.pointerContainer = map.getContainer();
    this.pointerContainer.addEventListener('pointermove', this.onPointer, {passive: true});
    this.pointerContainer.addEventListener('pointerdown', this.onPointer, {capture: true, passive: true});
    this.pointerContainer.addEventListener('pointerleave', this.onPointerLeave, {passive: true});
    return this;
  }

  public onRemove(map: L.Map): this {
    if (this.pointerContainer) {
      this.pointerContainer.removeEventListener('pointermove', this.onPointer);
      this.pointerContainer.removeEventListener('pointerdown', this.onPointer, {capture: true});
      this.pointerContainer.removeEventListener('pointerleave', this.onPointerLeave);
      this.pointerContainer = null;
      this.lastPointer = null;
    }
    return super.onRemove(map);
  }

  _draw() {
    this.sortDrawOrder();
    (L.Canvas.prototype as any)._draw.call(this);
  }

  _redraw() {
    (L.Canvas.prototype as any)._redraw.call(this);
    if (this.lastPointer) {
      this.updatePointerTarget(this.lastPointer);
    }
  }

  public hitTest(point: L.Point): boolean {
    for (let order = this._drawFirst; order; order = order.next) {
      const layer = order.layer;
      if (layer.options.interactive && layer._containsPoint(point)) {
        return true;
      }
    }
    return false;
  }

  private sortDrawOrder() {
    const orders: CanvasDrawOrder[] = [];
    let sorted = true;
    for (let order = this._drawFirst; order; order = order.next) {
      if (orders.length && drawOrderY(orders[orders.length - 1]) > drawOrderY(order)) {
        sorted = false;
      }
      orders.push(order);
    }
    if (sorted) {
      return;
    }
    orders.sort((a, b) => drawOrderY(a) - drawOrderY(b));
    orders.forEach((order, index) => {
      order.prev = orders[index - 1] ?? null;
      order.next = orders[index + 1] ?? null;
    });
    this._drawFirst = orders[0];
    this._drawLast = orders[orders.length - 1];
  }

  private updatePointerTarget(e: PointerEvent) {
    const map = this._map;
    if (!map || !this._container || (map.dragging as L.Handler & {moving(): boolean})?.moving() || (map as any)._animatingZoom) {
      return;
    }
    const hit = this.hitTest(map.mouseEventToLayerPoint(e));
    if (hit !== this.pointerActive) {
      this.pointerActive = hit;
      this._container.style.pointerEvents = hit ? '' : 'none';
      if (!hit) {
        this.leaveHoveredLayer(e);
      }
    }
  }

  private leaveHoveredLayer(e: PointerEvent) {
    const layer = this._hoveredLayer;
    if (layer) {
      L.DomUtil.removeClass(this._container, 'leaflet-interactive');
      this._hoveredLayer = null;
      this._mouseHoverThrottled = false;
      const containerPoint = this._map.mouseEventToContainerPoint(e);
      layer.fire('mouseout', {
        originalEvent: e,
        containerPoint,
        layerPoint: this._map.containerPointToLayerPoint(containerPoint),
        latlng: this._map.containerPointToLatLng(containerPoint)
      });
    }
  }
}
