// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
import L from 'leaflet';
import { FormattedData } from '@shared/models/widget.models';
import { TbMapDatasource } from '@shared/models/widget/maps/map.models';
import { lruGet, lruSet } from '@home/components/widget/lib/maps/data-layer/lru-cache';

export interface TbCanvasIconMarkerOptions extends L.CircleMarkerOptions {
  icon: L.Icon | L.DivIcon;
  tbMarkerData?: FormattedData<TbMapDatasource>;
}

interface CanvasMarkerImage {
  image: HTMLImageElement;
  loaded: boolean;
  failed: boolean;
  sprites: Map<string, CanvasMarkerSprite>;
}

interface CanvasMarkerSprite {
  imageEntry: CanvasMarkerImage;
  width: number;
  height: number;
  ratio: number;
  source: HTMLCanvasElement | null;
  failed: boolean;
  waiting: Set<TbCanvasIconMarker>;
}

const CANVAS_MARKER_IMAGE_CACHE_SIZE = 256;

const SVG_BASE64_DATA_URI_PREFIX = 'data:image/svg+xml;base64,';

const canvasMarkerImages = new Map<string, CanvasMarkerImage>();

let activeCanvasRenderers = 0;

const svgAttribute = (tag: string, name: string): string | null => {
  const match = new RegExp(`\\s${name}\\s*=\\s*["']([^"']*)["']`, 'i').exec(tag);
  return match ? match[1] : null;
};

const isAbsoluteSvgLength = (value: string | null): boolean => !!value && /^\s*[\d.]+(px)?\s*$/i.test(value);

const normalizeSvgRoot = (svg: string): string => {
  const match = /<svg\b[^>]*>/i.exec(svg);
  if (!match) {
    return svg;
  }
  let tag = match[0];
  if (!isAbsoluteSvgLength(svgAttribute(tag, 'width')) || !isAbsoluteSvgLength(svgAttribute(tag, 'height'))) {
    const viewBox = (svgAttribute(tag, 'viewBox') ?? '').trim().split(/[\s,]+/).map(Number);
    if (viewBox.length === 4 && viewBox[2] > 0 && viewBox[3] > 0) {
      tag = tag.replace(/\s(width|height)\s*=\s*["'][^"']*["']/gi, '')
        .replace(/^<svg\b/i, `<svg width="${viewBox[2]}" height="${viewBox[3]}"`);
    }
  }
  if (tag === match[0]) {
    return svg;
  }
  return svg.substring(0, match.index) + tag + svg.substring(match.index + match[0].length);
};

const urlImageSrc = (url: string): string => {
  if (!url.startsWith(SVG_BASE64_DATA_URI_PREFIX)) {
    return url;
  }
  let svg: string;
  try {
    svg = atob(url.substring(SVG_BASE64_DATA_URI_PREFIX.length));
  } catch {
    return url;
  }
  const normalized = normalizeSvgRoot(svg);
  return normalized === svg ? url : SVG_BASE64_DATA_URI_PREFIX + btoa(normalized);
};

const settleImage = (entry: CanvasMarkerImage, loaded: boolean) => {
  entry.loaded = loaded;
  entry.failed = !loaded;
  entry.sprites.forEach(sprite => {
    if (loaded) {
      sprite.waiting.forEach(marker => marker.spriteReady(sprite));
    }
    sprite.waiting.clear();
  });
};

const canvasMarkerImage = (url: string): CanvasMarkerImage => {
  const cached = lruGet(canvasMarkerImages, url);
  if (cached) {
    return cached;
  }
  const image = new Image();
  const entry: CanvasMarkerImage = {image, loaded: false, failed: false, sprites: new Map()};
  image.onload = () => settleImage(entry, true);
  image.onerror = () => {
    if (canvasMarkerImages.get(url) === entry) {
      canvasMarkerImages.delete(url);
    }
    settleImage(entry, false);
  };
  image.src = urlImageSrc(url);
  lruSet(canvasMarkerImages, url, entry, CANVAS_MARKER_IMAGE_CACHE_SIZE);
  return entry;
};

const canvasPixelRatio = (): number => L.Browser.retina ? 2 : 1;

const rasterizeSprite = (sprite: CanvasMarkerSprite) => {
  const canvas = document.createElement('canvas');
  canvas.width = Math.max(1, Math.round(sprite.width * sprite.ratio));
  canvas.height = Math.max(1, Math.round(sprite.height * sprite.ratio));
  const ctx = canvas.getContext('2d');
  if (!ctx) {
    sprite.failed = true;
    return;
  }
  ctx.imageSmoothingQuality = 'high';
  try {
    ctx.drawImage(sprite.imageEntry.image, 0, 0, canvas.width, canvas.height);
  } catch {
    sprite.failed = true;
    return;
  }
  sprite.source = canvas;
};

const ensureSprite = (sprite: CanvasMarkerSprite): boolean => {
  if (sprite.source) {
    return true;
  }
  const entry = sprite.imageEntry;
  if (sprite.failed || entry.failed) {
    return false;
  }
  if (!entry.loaded && entry.image.complete && entry.image.naturalWidth > 0) {
    entry.loaded = true;
  }
  if (entry.loaded) {
    rasterizeSprite(sprite);
    return !!sprite.source;
  }
  return false;
};

const canvasMarkerSprite = (icon: L.Icon | L.DivIcon, size: L.Point): CanvasMarkerSprite | null => {
  if (!(size.x > 0) || !(size.y > 0)) {
    return null;
  }
  const url = (icon.options as L.IconOptions).iconUrl;
  if (!url) {
    return null;
  }
  const entry = canvasMarkerImage(url);
  const ratio = canvasPixelRatio();
  const spriteKey = `${size.x}|${size.y}|${ratio}`;
  let sprite = entry.sprites.get(spriteKey);
  if (!sprite) {
    sprite = {imageEntry: entry, width: size.x, height: size.y, ratio, source: null, failed: false, waiting: new Set()};
    entry.sprites.set(spriteKey, sprite);
  }
  return sprite;
};

const toPoint = (value: L.PointExpression | undefined, fallback: L.Point): L.Point =>
  value ? L.point(value) : fallback;

interface CanvasDrawOrder {
  layer: TbCanvasIconMarker;
  prev: CanvasDrawOrder;
  next: CanvasDrawOrder;
}

export class TbCanvasIconMarker extends L.CircleMarker {

  declare options: TbCanvasIconMarkerOptions;
  declare _map: L.Map;
  declare _latlng: L.LatLng;
  declare _point: L.Point;
  declare _pxBounds: L.Bounds;
  declare _renderer: TbMarkersCanvasRenderer;
  declare _empty: () => boolean;
  declare _order: CanvasDrawOrder;

  public drawIndex = 0;
  public gridRange: number[] = null;

  private sprite: CanvasMarkerSprite = null;
  private drawnSprite: CanvasMarkerSprite = null;
  private iconSize: L.Point;
  private iconAnchor: L.Point;

  constructor(latlng: L.LatLngExpression, options: TbCanvasIconMarkerOptions) {
    super(latlng, options);
    this.applyIcon(options.icon);
  }

  public setIcon(icon: L.Icon | L.DivIcon): this {
    const prevSprite = this.sprite;
    const prevSize = this.iconSize;
    const prevAnchor = this.iconAnchor;
    this.options.icon = icon;
    this.applyIcon(icon);
    if (!prevSize.equals(this.iconSize)) {
      this.drawnSprite = null;
    }
    if (this._map) {
      if (!prevSize.equals(this.iconSize) || !prevAnchor.equals(this.iconAnchor)) {
        this.redraw();
      } else if (prevSprite !== this.sprite) {
        this._renderer._requestRedraw(this);
      }
    }
    return this;
  }

  public onRemove(map: L.Map): this {
    this.sprite?.waiting.delete(this);
    return super.onRemove(map);
  }

  public spriteReady(sprite: CanvasMarkerSprite) {
    if (sprite === this.sprite && this._map) {
      this._renderer._requestRedraw(this);
    }
  }

  public drawOn(ctx: CanvasRenderingContext2D) {
    const sprite = this.sprite;
    if (!sprite || !this._pxBounds || this._empty()) {
      return;
    }
    let source: HTMLCanvasElement;
    if (ensureSprite(sprite)) {
      this.drawnSprite = sprite;
      source = sprite.source;
    } else if (sprite.failed || sprite.imageEntry.failed) {
      this.drawnSprite = null;
      return;
    } else {
      sprite.waiting.add(this);
      source = this.drawnSprite?.source;
      if (!source) {
        return;
      }
    }
    const min = this._pxBounds.min;
    ctx.drawImage(source, min.x, min.y, this.iconSize.x, this.iconSize.y);
  }

  _updateBounds() {
    const min = this._point.subtract(this.iconAnchor).round();
    this._pxBounds = L.bounds(min, min.add(this.iconSize));
    this._renderer.layerBoundsChanged(this);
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
    const sprite = canvasMarkerSprite(icon, this.iconSize);
    if (sprite !== this.sprite) {
      this.sprite?.waiting.delete(this);
      this.sprite = sprite;
    }
  }
}

const GRID_CELL_SIZE = 128;

const GRID_ROW_STRIDE = 1048576;

const MAX_DIRTY_RECTS = 64;

const FULL_REDRAW_AREA_RATIO = 0.5;

const gridKey = (cx: number, cy: number): number => cx * GRID_ROW_STRIDE + cy;

const gridRange = (bounds: L.Bounds): number[] => [
  Math.floor(bounds.min.x / GRID_CELL_SIZE),
  Math.floor(bounds.min.y / GRID_CELL_SIZE),
  Math.floor(bounds.max.x / GRID_CELL_SIZE),
  Math.floor(bounds.max.y / GRID_CELL_SIZE)
];

const forEachCell = (range: number[], fn: (key: number) => void) => {
  for (let cx = range[0]; cx <= range[2]; cx++) {
    for (let cy = range[1]; cy <= range[3]; cy++) {
      fn(gridKey(cx, cy));
    }
  }
};

const sameRange = (a: number[], b: number[]): boolean =>
  a[0] === b[0] && a[1] === b[1] && a[2] === b[2] && a[3] === b[3];

const boundsArea = (bounds: L.Bounds): number => {
  const size = bounds.getSize();
  return size.x * size.y;
};

const drawOrderY = (order: CanvasDrawOrder): number => order.layer._point?.y ?? 0;

export class TbMarkersCanvasRenderer extends L.Canvas {

  declare _map: L.Map;
  declare _container: HTMLCanvasElement;
  declare _ctx: CanvasRenderingContext2D;
  declare _bounds: L.Bounds;
  declare _zoom: number;
  declare _update: () => void;
  declare _clear: () => void;
  declare _onMouseMove: (e: MouseEvent) => void;
  declare _drawFirst: CanvasDrawOrder;
  declare _drawLast: CanvasDrawOrder;
  declare _layers: {[id: number]: TbCanvasIconMarker};
  declare _hoveredLayer: TbCanvasIconMarker;
  declare _mouseHoverThrottled: boolean;
  declare _postponeUpdatePaths: boolean;
  declare _redrawRequest: number;
  declare _requestRedraw: (layer: TbCanvasIconMarker) => void;
  declare _fireEvent: (layers: L.Layer[] | false, e: Event, type?: string) => void;
  declare _handleMouseOut: (e: Event) => void;

  private dirtyRects: L.Bounds[] = [];
  private dirtyUnion: L.Bounds = null;
  private fullRedraw = false;
  private orderDirty = false;
  private grid = new Map<number, Set<TbCanvasIconMarker>>();
  private gridValid = false;
  private pointerActive = false;
  private lastPointerContainerPoint: L.Point = null;

  private readonly onPointer = (e: PointerEvent) => {
    this.lastPointerContainerPoint = this._map ? this._map.mouseEventToContainerPoint(e) : null;
    this.updatePointerTarget();
  };

  private readonly onClickCapture = (e: MouseEvent) => {
    const target = e.target as Node;
    if (!this._map || !this._container || !this.pointerActive || target === this._container ||
      !(target instanceof Node) || !target.contains(this._container)) {
      return;
    }
    if (this.hitLayer(this._map.mouseEventToLayerPoint(e))) {
      L.DomEvent.stopPropagation(e);
      this._onClick(e);
    }
  };

  private readonly onPointerLeave = (e: PointerEvent) => {
    this.lastPointerContainerPoint = null;
    if (this._container && e.pointerType === 'mouse') {
      this.setPointerActive(false);
    }
  };

  public onAdd(map: L.Map): this {
    activeCanvasRenderers++;
    super.onAdd(map);
    this._container.style.pointerEvents = 'none';
    this.pointerActive = false;
    const container = map.getContainer();
    container.addEventListener('pointermove', this.onPointer, {passive: true});
    container.addEventListener('pointerdown', this.onPointer, {capture: true, passive: true});
    container.addEventListener('pointerleave', this.onPointerLeave, {passive: true});
    container.addEventListener('click', this.onClickCapture, {capture: true});
    return this;
  }

  public onRemove(map: L.Map): this {
    const container = map.getContainer();
    container.removeEventListener('pointermove', this.onPointer);
    container.removeEventListener('pointerdown', this.onPointer, {capture: true});
    container.removeEventListener('pointerleave', this.onPointerLeave);
    container.removeEventListener('click', this.onClickCapture, {capture: true});
    this.lastPointerContainerPoint = null;
    this.resetDirty();
    this.invalidateGrid();
    activeCanvasRenderers--;
    if (!activeCanvasRenderers) {
      canvasMarkerImages.clear();
    }
    return super.onRemove(map);
  }

  public getEvents(): {[name: string]: L.LeafletEventHandlerFn} {
    const events = super.getEvents();
    events.move = this.onMapMove;
    return events;
  }

  public layerBoundsChanged(layer: TbCanvasIconMarker) {
    if (!this.orderDirty && layer._order) {
      const order = layer._order;
      const y = layer._point.y;
      if ((order.prev && drawOrderY(order.prev) > y) || (order.next && y > drawOrderY(order.next))) {
        this.orderDirty = true;
      }
    }
    if (this.gridValid && this._layers[L.Util.stamp(layer)] === layer) {
      this.updateGridCells(layer);
    }
  }

  public hitLayer(point: L.Point): TbCanvasIconMarker | null {
    this.ensureOrder();
    this.ensureGrid();
    const cell = this.grid.get(gridKey(Math.floor(point.x / GRID_CELL_SIZE), Math.floor(point.y / GRID_CELL_SIZE)));
    let result: TbCanvasIconMarker = null;
    cell?.forEach(layer => {
      if (layer.options.interactive && layer._containsPoint(point) && (!result || layer.drawIndex > result.drawIndex)) {
        result = layer;
      }
    });
    return result;
  }

  _initContainer() {
    (L.Canvas.prototype as any)._initContainer.call(this);
    L.DomEvent.on(this._container, 'mouseover', this._onMouseMove, this);
  }

  _initPath(layer: TbCanvasIconMarker) {
    (L.Canvas.prototype as any)._initPath.call(this, layer);
    const prev = layer._order.prev;
    layer.drawIndex = prev ? prev.layer.drawIndex + 1 : 0;
  }

  _removePath(layer: TbCanvasIconMarker) {
    this.removeFromGrid(layer);
    (L.Canvas.prototype as any)._removePath.call(this, layer);
  }

  _onZoomEnd() {
    this.invalidateGrid();
    this.orderDirty = true;
    (L.Canvas.prototype as any)._onZoomEnd.call(this);
  }

  _reset() {
    this.invalidateGrid();
    this.orderDirty = true;
    (L.Canvas.prototype as any)._reset.call(this);
  }

  _updatePaths() {
    if (this._postponeUpdatePaths) {
      return;
    }
    this.fullRedraw = true;
    this._redraw();
  }

  _extendRedrawBounds(layer: TbCanvasIconMarker) {
    const bounds = layer._pxBounds;
    if (!bounds || this.fullRedraw) {
      return;
    }
    const rect = L.bounds(bounds.min.subtract([1, 1]).floor(), bounds.max.add([1, 1]).ceil());
    if (this.dirtyRects.length < MAX_DIRTY_RECTS + 1) {
      this.dirtyRects.push(rect);
    }
    this.dirtyUnion = this.dirtyUnion ? this.dirtyUnion.extend(rect.min).extend(rect.max) : L.bounds(rect.min, rect.max);
  }

  _redraw() {
    if (this._redrawRequest) {
      L.Util.cancelAnimFrame(this._redrawRequest);
      this._redrawRequest = null;
    }
    if (!this._ctx || !this._map) {
      this.resetDirty();
      return;
    }
    if (this.fullRedraw) {
      this.redrawAll();
    } else if (this.dirtyRects.length) {
      if (this.dirtyRects.length <= MAX_DIRTY_RECTS) {
        this.dirtyRects.forEach(rect => this.redrawRect(rect));
      } else if (this._bounds && boundsArea(this.dirtyUnion) > boundsArea(this._bounds) * FULL_REDRAW_AREA_RATIO) {
        this.redrawAll();
      } else {
        this.redrawRect(this.dirtyUnion);
      }
    }
    this.resetDirty();
    this.updatePointerTarget();
  }

  _draw() {
    this.ensureOrder();
    const ctx = this._ctx;
    for (let order = this._drawFirst; order; order = order.next) {
      order.layer.drawOn(ctx);
    }
  }

  _onClick(e: MouseEvent) {
    const map = this._map;
    const layer = this.hitLayer(map.mouseEventToLayerPoint(e));
    const isClick = e.type === 'click' || e.type === 'preclick';
    const clicked = layer && (!isClick || !(map as any)._draggableMoved(layer)) ? layer : null;
    this._fireEvent(clicked ? [clicked] : false, e);
  }

  _handleMouseHover(e: MouseEvent, point: L.Point) {
    if (this._mouseHoverThrottled) {
      return;
    }
    const candidate = this.hitLayer(point);
    if (candidate !== this._hoveredLayer) {
      this._handleMouseOut(e);
      if (candidate) {
        L.DomUtil.addClass(this._container, 'leaflet-interactive');
        this._fireEvent([candidate], e, 'mouseover');
        this._hoveredLayer = candidate;
      }
    }
    this._fireEvent(this._hoveredLayer ? [this._hoveredLayer] : false, e, 'mousemove');
    this._mouseHoverThrottled = true;
    setTimeout(() => {
      this._mouseHoverThrottled = false;
    }, 32);
  }

  private onMapMove() {
    const map = this._map;
    if (!map || !this._bounds || (map as any)._animatingZoom || map.getZoom() !== this._zoom) {
      return;
    }
    const min = map.containerPointToLayerPoint([0, 0]);
    if (!this._bounds.contains(L.bounds(min, min.add(map.getSize())))) {
      this._update();
    }
  }

  private resetDirty() {
    this.dirtyRects = [];
    this.dirtyUnion = null;
    this.fullRedraw = false;
  }

  private redrawAll() {
    this._clear();
    this._draw();
  }

  private redrawRect(rect: L.Bounds) {
    if (!this._bounds || !this._bounds.intersects(rect)) {
      return;
    }
    const ctx = this._ctx;
    const size = rect.getSize();
    ctx.clearRect(rect.min.x, rect.min.y, size.x, size.y);
    const layers = this.layersIn(rect);
    if (!layers.length) {
      return;
    }
    ctx.save();
    ctx.beginPath();
    ctx.rect(rect.min.x, rect.min.y, size.x, size.y);
    ctx.clip();
    layers.forEach(layer => layer.drawOn(ctx));
    ctx.restore();
  }

  private layersIn(rect: L.Bounds): TbCanvasIconMarker[] {
    this.ensureOrder();
    this.ensureGrid();
    const found = new Set<TbCanvasIconMarker>();
    forEachCell(gridRange(rect), key => this.grid.get(key)?.forEach(layer => {
      if (layer._pxBounds.intersects(rect)) {
        found.add(layer);
      }
    }));
    return Array.from(found).sort((a, b) => a.drawIndex - b.drawIndex);
  }

  private ensureOrder() {
    if (!this.orderDirty) {
      return;
    }
    this.orderDirty = false;
    const orders: CanvasDrawOrder[] = [];
    let sorted = true;
    for (let order = this._drawFirst; order; order = order.next) {
      if (orders.length && drawOrderY(orders[orders.length - 1]) > drawOrderY(order)) {
        sorted = false;
      }
      orders.push(order);
    }
    if (!sorted) {
      orders.sort((a, b) => drawOrderY(a) - drawOrderY(b));
      orders.forEach((order, index) => {
        order.prev = orders[index - 1] ?? null;
        order.next = orders[index + 1] ?? null;
      });
      this._drawFirst = orders[0] ?? null;
      this._drawLast = orders[orders.length - 1] ?? null;
    }
    orders.forEach((order, index) => {
      order.layer.drawIndex = index;
    });
  }

  private invalidateGrid() {
    this.gridValid = false;
    this.grid.clear();
  }

  private ensureGrid() {
    if (this.gridValid) {
      return;
    }
    for (const id of Object.keys(this._layers)) {
      this.addToGrid(this._layers[id]);
    }
    this.gridValid = true;
  }

  private updateGridCells(layer: TbCanvasIconMarker) {
    if (layer.gridRange && layer._pxBounds && sameRange(layer.gridRange, gridRange(layer._pxBounds))) {
      return;
    }
    this.removeFromGrid(layer);
    this.addToGrid(layer);
  }

  private addToGrid(layer: TbCanvasIconMarker) {
    if (!layer._pxBounds) {
      return;
    }
    const range = gridRange(layer._pxBounds);
    forEachCell(range, key => {
      let cell = this.grid.get(key);
      if (!cell) {
        cell = new Set();
        this.grid.set(key, cell);
      }
      cell.add(layer);
    });
    layer.gridRange = range;
  }

  private removeFromGrid(layer: TbCanvasIconMarker) {
    const range = layer.gridRange;
    layer.gridRange = null;
    if (!range || !this.gridValid) {
      return;
    }
    forEachCell(range, key => {
      const cell = this.grid.get(key);
      if (cell) {
        cell.delete(layer);
        if (!cell.size) {
          this.grid.delete(key);
        }
      }
    });
  }

  private updatePointerTarget() {
    const map = this._map;
    if (!map || !this._container || !this.lastPointerContainerPoint ||
      (map.dragging as L.Handler & {moving(): boolean})?.moving() || (map as any)._animatingZoom) {
      return;
    }
    this.setPointerActive(!!this.hitLayer(map.containerPointToLayerPoint(this.lastPointerContainerPoint)));
  }

  private setPointerActive(active: boolean) {
    if (active !== this.pointerActive) {
      this.pointerActive = active;
      this._container.style.pointerEvents = active ? '' : 'none';
    }
  }
}
