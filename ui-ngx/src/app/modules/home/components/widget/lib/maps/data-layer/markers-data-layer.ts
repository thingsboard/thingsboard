// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
import {
  BaseMarkerShapeSettings,
  ClusterMarkerColorFunction,
  DataLayerColorSettings,
  DataLayerColorType,
  defaultBaseMarkersDataLayerSettings,
  isMarkersCanvasRenderingApplied,
  isValidLatLng,
  loadImageWithAspect,
  MapDataLayerType,
  MapType,
  MarkerIconInfo,
  MarkerIconSettings,
  MarkerImageFunction,
  MarkerImageInfo,
  MarkerImageSettings,
  MarkerImageType,
  MarkerPositionFunction,
  MarkersDataLayerSettings,
  MarkerShapeSettings,
  MarkerType,
  TbMapDatasource,
  TripsDataLayerSettings
} from '@shared/models/widget/maps/map.models';
import L, { FeatureGroup } from 'leaflet';
import { DataKey, FormattedData } from '@shared/models/widget.models';
import { forkJoin, Observable, of, Subscription, throwError } from 'rxjs';
import { CompiledTbFunction } from '@shared/models/js-function.models';
import {
  deepClone,
  isDefined,
  isDefinedAndNotNull,
  isEmptyStr,
  isEqual,
  parseTbFunction, plainColorFromVariable,
  safeExecuteTbFunction
} from '@core/utils';
import { catchError, map, shareReplay, switchMap } from 'rxjs/operators';
import tinycolor from 'tinycolor2';
import { ImagePipe } from '@shared/pipe/image.pipe';
import { TbMap } from '@home/components/widget/lib/maps/map';
import {
  createColorMarkerIconElement,
  createColorMarkerShapeBitmapURI,
  MarkerIconContainer,
  MarkerShape,
  markerRasterScale,
  rasterizeSvgElement,
  svgElementToDataURI
} from '@shared/models/widget/maps/marker-shape.models';
import { MatIconRegistry } from '@angular/material/icon';
import { isSvgIcon } from '@shared/models/icon.models';
import { DomSanitizer } from '@angular/platform-browser';
import {
  TbLatestDataLayerItem,
  TbLatestMapDataLayer,
  UnplacedMapDataItem
} from '@home/components/widget/lib/maps/data-layer/latest-map-data-layer';
import { TbImageMap } from '@home/components/widget/lib/maps/image-map';
import { lruGet, lruSet } from '@home/components/widget/lib/maps/data-layer/lru-cache';
import { DataLayerColorProcessor, TbMapDataLayer } from '@home/components/widget/lib/maps/data-layer/map-data-layer';
import {
  TbCanvasIconMarker,
  TbMarkersCanvasRenderer
} from '@home/components/widget/lib/maps/data-layer/canvas-icon-marker';
import {
  isMarkerCullingActive,
  isMarkerCullingMapAlive,
  MARKER_MOUNT_CHUNK_SIZE,
  MARKER_MOUNT_FRAME_BUDGET_MS,
  markerCullingBounds,
  shouldMountMarker
} from '@home/components/widget/lib/maps/data-layer/marker-culling';

export class MarkerDataProcessor<S extends MarkersDataLayerSettings = MarkersDataLayerSettings> {

  private static readonly MARKER_ICON_CACHE_SIZE = 256;

  private positionFunction: CompiledTbFunction<MarkerPositionFunction>;
  private markerIconProcessor: MarkerIconProcessor<any>;
  private markerIconCache = new Map<string, MarkerIconInfo>();
  private markerAssetCache = new Map<string, Observable<unknown>>();

  constructor(public dataLayer: TbMapDataLayer,
              private settings: S,
              public markerOffset: L.LatLngTuple,
              public tooltipOffset: L.LatLngTuple) {
  }

  public setup(): Observable<any> {
    this.markerIconProcessor = MarkerIconProcessor.fromSettings(this, this.settings);
    const setup$: Observable<void>[] = [this.markerIconProcessor.setup()];
    if (this.dataLayer.mapType() === MapType.image) {
      setup$.push(
        parseTbFunction<MarkerPositionFunction>(this.dataLayer.getCtx().http, this.settings.positionFunction, ['origXPos', 'origYPos', 'data', 'dsData', 'aspect']).pipe(
          map((parsed) => {
            this.positionFunction = parsed;
            return null;
          })
        )
      );
    }
    return forkJoin(setup$).pipe(map(() => null));
  }

  public extractLocation(data: FormattedData<TbMapDatasource>, dsData: FormattedData<TbMapDatasource>[]): L.LatLng {
    let locationData = this.extractLocationData(data);
    if (locationData) {
      if (this.dataLayer.mapType() === MapType.image && this.positionFunction) {
        const imageMap = this.dataLayer.getMap() as TbImageMap;
        locationData = this.positionFunction.execute(locationData.x, locationData.y, data, dsData, imageMap.getAspect()) || {x: 0, y: 0};
      }
      return this.dataLayer.getMap().locationDataToLatLng(locationData);
    } else {
      return null;
    }
  }

  public extractLocationData(data: FormattedData<TbMapDatasource>):  {x: number; y: number} {
    if (data) {
      const xKeyVal = data[this.settings.xKey.label];
      const yKeyVal = data[this.settings.yKey.label];
      switch (this.dataLayer.mapType()) {
        case MapType.geoMap:
          if (!isValidLatLng(xKeyVal, yKeyVal)) {
            return null;
          }
          break;
        case MapType.image:
          if (!isDefinedAndNotNull(xKeyVal) || isEmptyStr(xKeyVal) || isNaN(xKeyVal) || !isDefinedAndNotNull(yKeyVal) || isEmptyStr(yKeyVal) || isNaN(yKeyVal)) {
            return null;
          }
          break;
      }
      return {x: xKeyVal, y: yKeyVal};
    } else {
      return null;
    }
  }

  public createMarkerIcon(data: FormattedData<TbMapDatasource>,
                          dsData: FormattedData<TbMapDatasource>[],
                          rotationAngle?: number): Observable<MarkerIconInfo> {
    return this.markerIconProcessor.createMarkerIcon(data, dsData, rotationAngle);
  }

  public createDefaultMarkerIcon(rotationAngle = 0): Observable<MarkerIconInfo> {
    const color = plainColorFromVariable(this.settings.markerShape?.color?.color || '#307FE5');
    return this.createColoredMarkerShape(MarkerShape.markerShape1, tinycolor(color), rotationAngle);
  }

  public createColoredMarkerShape(shape: MarkerShape, color: tinycolor.Instance, rotationAngle = 0, size = 34): Observable<MarkerIconInfo> {
    const assetKey = `shape|${shape}|${color.toHex8()}|${size}|${markerRasterScale()}`;
    return this.cachedMarkerIcon(assetKey, rotationAngle,
      () => createColorMarkerShapeBitmapURI(this.dataLayer.getCtx().$injector.get(MatIconRegistry),
        this.dataLayer.getCtx().$injector.get(DomSanitizer), shape, color, size),
      (iconUrl: string) => this.buildColoredMarkerShape(iconUrl, rotationAngle, size));
  }

  public createColoredMarkerIcon(iconContainer: MarkerIconContainer,
                                 icon: string, color: tinycolor.Instance, rotationAngle = 0, size = 34): Observable<MarkerIconInfo> {
    const loadElement = () => createColorMarkerIconElement(this.dataLayer.getCtx().$injector.get(MatIconRegistry),
      this.dataLayer.getCtx().$injector.get(DomSanitizer), iconContainer, icon, color);
    if (rotationAngle === 0 && !this.isRotatableMarker() && isSvgIcon(icon)) {
      const bitmapAssetKey = `iconBitmap|${iconContainer}|${icon}|${color.toHex8()}|${size}|${markerRasterScale()}`;
      return this.cachedMarkerIcon(bitmapAssetKey, 0,
        () => loadElement().pipe(
          switchMap((element) => rasterizeSvgElement(element, size).pipe(
            map((bitmapUri): MarkerIconBitmapAsset => ({element, bitmapUri}))
          ))
        ),
        (asset: MarkerIconBitmapAsset) => this.buildSvgIconMarker(asset, size));
    }
    const assetKey = `icon|${iconContainer}|${icon}|${color.toHex8()}|${size}`;
    return this.cachedMarkerIcon(assetKey, rotationAngle, loadElement,
      (element: SVGElement) => this.buildColoredMarkerIcon(element, rotationAngle, size));
  }

  private isRotatableMarker(): boolean {
    return (this.settings as Partial<TripsDataLayerSettings>).rotateMarker === true;
  }

  private cachedMarkerIcon<T>(assetKey: string, rotationAngle: number,
                              loadAsset: () => Observable<T>,
                              buildIcon: (asset: T) => MarkerIconInfo): Observable<MarkerIconInfo> {
    const cachedIcon = rotationAngle === 0 ? lruGet(this.markerIconCache, assetKey) : undefined;
    let result: Observable<MarkerIconInfo>;
    if (cachedIcon) {
      result = of(cachedIcon);
    } else {
      let asset$ = lruGet(this.markerAssetCache, assetKey) as Observable<T>;
      if (!asset$) {
        const shared$: Observable<T> = loadAsset().pipe(
          catchError((error) => {
            if (this.markerAssetCache.get(assetKey) === shared$) {
              this.markerAssetCache.delete(assetKey);
            }
            return throwError(() => error);
          }),
          shareReplay({bufferSize: 1, refCount: false})
        );
        lruSet(this.markerAssetCache, assetKey, shared$, MarkerDataProcessor.MARKER_ICON_CACHE_SIZE);
        asset$ = shared$;
      }
      result = asset$.pipe(
        map((asset) => {
          const iconInfo = buildIcon(asset);
          if (rotationAngle === 0) {
            lruSet(this.markerIconCache, assetKey, iconInfo, MarkerDataProcessor.MARKER_ICON_CACHE_SIZE);
          }
          return iconInfo;
        })
      );
    }
    return result;
  }

  private buildColoredMarkerShape(iconUrl: string, rotationAngle: number, size: number): MarkerIconInfo {
    if (rotationAngle === 0) {
      return this.buildImageMarkerIcon(iconUrl, size);
    }
    const style = `background-image: url(${iconUrl}); background-size: contain; transform: rotate(${rotationAngle}deg); height: ${size}px; width: ${size}px;`;
    return {
      size: [size, size],
      icon: this.buildDivIcon(`<div style="${style}"></div>`, size)
    };
  }

  private buildImageMarkerIcon(iconUrl: string, size: number): MarkerIconInfo {
    return {
      size: [size, size],
      icon: L.icon({iconUrl, ...this.iconGeometry(size)})
    };
  }

  private buildSvgIconMarker(asset: MarkerIconBitmapAsset, size: number): MarkerIconInfo {
    if (isMarkersCanvasRenderingApplied(this.settings)) {
      return this.buildImageMarkerIcon(asset.bitmapUri ?? svgElementToDataURI(asset.element), size);
    }
    return asset.bitmapUri ? this.buildBitmapMarkerIcon(asset.bitmapUri, size) : this.buildColoredMarkerIcon(asset.element, 0, size);
  }

  private buildBitmapMarkerIcon(bitmapUri: string, size: number): MarkerIconInfo {
    return {
      size: [size, size],
      icon: this.buildDivIcon(
        `<img class="tb-marker-icon-image" src="${bitmapUri}" alt="" draggable="false" style="width: ${size}px; height: ${size}px;">`, size)
    };
  }

  private buildColoredMarkerIcon(sourceElement: SVGElement, rotationAngle: number, size: number): MarkerIconInfo {
    let html = sourceElement.outerHTML;
    if (rotationAngle !== 0) {
      const element = sourceElement.cloneNode(true) as SVGElement;
      element.style.transform = `rotate(${rotationAngle}deg)`;
      html = element.outerHTML;
    }
    return {
      size: [size, size],
      icon: this.buildDivIcon(html, size)
    };
  }

  private buildDivIcon(html: string, size: number): L.DivIcon {
    return L.divIcon({html, className: 'tb-marker-div-icon', ...this.iconGeometry(size)});
  }

  private iconGeometry(size: number): Required<Pick<L.BaseIconOptions, 'iconSize' | 'iconAnchor' | 'popupAnchor'>> {
    return {
      iconSize: [size, size],
      iconAnchor: [size * this.markerOffset[0], size * this.markerOffset[1]],
      popupAnchor: [size * this.tooltipOffset[0], size * this.tooltipOffset[1]]
    };
  }
}


interface MarkerIconBitmapAsset {
  element: SVGElement;
  bitmapUri: string | null;
}

abstract class MarkerIconProcessor<S> {

  static fromSettings(dataProcessor: MarkerDataProcessor,
                      settings: MarkersDataLayerSettings): MarkerIconProcessor<any> {
    switch (settings.markerType) {
      case MarkerType.shape:
        return new ShapeMarkerIconProcessor(dataProcessor, settings.markerShape);
      case MarkerType.icon:
        return new IconMarkerIconProcessor(dataProcessor, settings.markerIcon);
      case MarkerType.image:
        return new ImageMarkerIconProcessor(dataProcessor, settings.markerImage);
    }
  }

  protected constructor(protected dataProcessor: MarkerDataProcessor,
                        protected settings: S) {}

  public abstract setup(): Observable<void>;

  public abstract createMarkerIcon(data: FormattedData<TbMapDatasource>,
                                   dsData: FormattedData<TbMapDatasource>[],
                                   rotationAngle?: number): Observable<MarkerIconInfo>;

}

abstract class BaseColorMarkerShapeProcessor<S extends BaseMarkerShapeSettings> extends MarkerIconProcessor<S> {

  private colorProcessor: DataLayerColorProcessor;
  private defaultMarkerIconInfo: MarkerIconInfo;

  protected constructor(protected dataProcessor: MarkerDataProcessor,
                        protected settings: S) {
    super(dataProcessor, settings);
  }

  public setup(): Observable<void> {
    const colorSettings = this.settings.color;
    this.colorProcessor = new DataLayerColorProcessor(this.dataProcessor.dataLayer, colorSettings);
    const setup$: Observable<void>[] = [this.colorProcessor.setup()];
    if (colorSettings.type === DataLayerColorType.constant) {
      const color = tinycolor(plainColorFromVariable(colorSettings.color));
      setup$.push(
        this.createMarkerShape(color, 0, this.settings.size).pipe(
          map((info) => {
              this.defaultMarkerIconInfo = info;
              return null;
          }))
      );
    }
    return forkJoin(setup$).pipe(map(() => null));
  }

  public createMarkerIcon(data: FormattedData<TbMapDatasource>, dsData: FormattedData<TbMapDatasource>[], rotationAngle = 0): Observable<MarkerIconInfo> {
    const colorSettings = this.settings.color;
    if (colorSettings.type === DataLayerColorType.constant && rotationAngle === 0) {
      return of(this.defaultMarkerIconInfo);
    } else {
      const color = this.colorProcessor.processColor(data, dsData);
      return this.createMarkerShape(tinycolor(color), rotationAngle, this.settings.size);
    }
  }

  protected abstract createMarkerShape(color: tinycolor.Instance, rotationAngle: number, size: number): Observable<MarkerIconInfo>;
}

class ShapeMarkerIconProcessor extends BaseColorMarkerShapeProcessor<MarkerShapeSettings> {

  constructor(protected dataProcessor: MarkerDataProcessor,
              protected settings: MarkerShapeSettings) {
    super(dataProcessor, settings);
  }

  protected createMarkerShape(color: tinycolor.Instance, rotationAngle: number, size: number): Observable<MarkerIconInfo> {
    return this.dataProcessor.createColoredMarkerShape(this.settings.shape, color, rotationAngle, size);
  }

}

class IconMarkerIconProcessor extends BaseColorMarkerShapeProcessor<MarkerIconSettings> {

  constructor(protected dataProcessor: MarkerDataProcessor,
              protected settings: MarkerIconSettings) {
    super(dataProcessor, settings);
  }

  protected createMarkerShape(color: tinycolor.Instance, rotationAngle: number, size: number): Observable<MarkerIconInfo> {
    return this.dataProcessor.createColoredMarkerIcon(this.settings.iconContainer, this.settings.icon, color, rotationAngle, size);
  }

}

class ImageMarkerIconProcessor extends MarkerIconProcessor<MarkerImageSettings> {

  private markerImageFunction: CompiledTbFunction<MarkerImageFunction>;

  private defaultMarkerIconInfo: MarkerIconInfo;

  constructor(protected dataProcessor: MarkerDataProcessor,
              protected settings: MarkerImageSettings) {
    super(dataProcessor, settings);
  }

  public setup(): Observable<void> {
    if (this.settings.type === MarkerImageType.function) {
      return parseTbFunction<MarkerImageFunction>(this.dataProcessor.dataLayer.getCtx().http, this.settings.imageFunction, ['data', 'images', 'dsData']).pipe(
        map((parsed) => {
          this.markerImageFunction = parsed;
          return null;
        })
      );
    } else {
      const currentImage: MarkerImageInfo = {
        url: this.settings.image,
        size: this.settings.imageSize || 34
      };
      return this.loadMarkerIconInfo(currentImage, 0).pipe(
        map((iconInfo) => {
            this.defaultMarkerIconInfo = iconInfo;
            return null;
          }
        ));
    }
  }

  public createMarkerIcon(data: FormattedData<TbMapDatasource>, dsData: FormattedData<TbMapDatasource>[], rotationAngle = 0): Observable<MarkerIconInfo> {
    if (this.settings.type === MarkerImageType.function) {
      const currentImage: MarkerImageInfo = safeExecuteTbFunction(this.markerImageFunction, [data, this.settings.images, dsData]);
      return this.loadMarkerIconInfo(currentImage, rotationAngle);
    } else if (rotationAngle === 0) {
      return of(this.defaultMarkerIconInfo);
    } else {
      const currentImage: MarkerImageInfo = {
        url: this.settings.image,
        size: this.settings.imageSize || 34
      };
      return this.loadMarkerIconInfo(currentImage, rotationAngle);
    }
  }

  private loadMarkerIconInfo(image: MarkerImageInfo, rotationAngle = 0): Observable<MarkerIconInfo> {
    if (image && image.url) {
      return loadImageWithAspect(this.dataProcessor.dataLayer.getCtx().$injector.get(ImagePipe), image.url).pipe(
        switchMap((aspectImage) => {
          if (aspectImage?.aspect) {
            let width: number;
            let height: number;
            if (aspectImage.aspect > 1) {
              width = image.size;
              height = image.size / aspectImage.aspect;
            } else {
              width = image.size * aspectImage.aspect;
              height = image.size;
            }
            let iconAnchor = image.markerOffset;
            let popupAnchor = image.tooltipOffset;
            if (!iconAnchor) {
              iconAnchor = [width * this.dataProcessor.markerOffset[0], height * this.dataProcessor.markerOffset[1]];
            }
            if (!popupAnchor) {
              popupAnchor = [width * this.dataProcessor.tooltipOffset[0], height * this.dataProcessor.tooltipOffset[1]];
            }
            let icon: L.Icon<L.BaseIconOptions>;
            if (rotationAngle === 0) {
              icon = L.icon({
                iconUrl: aspectImage.url,
                iconSize: [width, height],
                iconAnchor,
                popupAnchor
              });
            } else {
              const style = `background-image: url(${aspectImage.url}); background-size: contain; transform: rotate(${rotationAngle}deg); height: ${height}px; width: ${width}px;`;
              icon = L.divIcon({
                html: `<div style="${style}"></div>`,
                className: 'tb-marker-div-icon',
                iconSize: [width, height],
                iconAnchor,
                popupAnchor
              });
            }
            const iconInfo: MarkerIconInfo = {
              size: [width, height],
              icon
            };
            return of(iconInfo);
          } else {
            return this.dataProcessor.createDefaultMarkerIcon(rotationAngle);
          }
        }),
        catchError(() => this.dataProcessor.createDefaultMarkerIcon(rotationAngle))
      );
    } else {
      return this.dataProcessor.createDefaultMarkerIcon(rotationAngle);
    }
  }
}

export const createPlaceholderMarkerIcon = (): L.DivIcon =>
  L.divIcon({ html: '', className: 'tb-marker-div-icon', iconSize: [0, 0] });

export const isSameMarkerIcon = (applied: MarkerIconInfo, next: MarkerIconInfo): boolean =>
  !!applied && (applied === next || (
    applied.icon.constructor === next.icon.constructor &&
    isEqual(applied.size, next.size) &&
    isEqual(applied.icon.options, next.icon.options)
  ));

const rotationFreeIconOptions = (options: L.DivIconOptions): L.DivIconOptions =>
  typeof options.html === 'string' ? {...options, html: options.html.replace(/rotate\([^)]*\)/, 'rotate()')} : options;

export const isRotationOnlyIconChange = (applied: MarkerIconInfo, next: MarkerIconInfo): boolean =>
  !!applied && applied.icon instanceof L.DivIcon && next.icon instanceof L.DivIcon &&
  isEqual(applied.size, next.size) &&
  isEqual(rotationFreeIconOptions(applied.icon.options), rotationFreeIconOptions(next.icon.options));

type TbMarkerLayer = L.Marker | TbCanvasIconMarker;

class TbMarkerDataLayerItem extends TbLatestDataLayerItem<MarkersDataLayerSettings, TbMarkersDataLayer, TbMarkerLayer> {

  private marker: TbMarkerLayer;
  private mounted: boolean;
  private removed = false;
  private visualsStale: boolean;
  private labelOffset: L.PointTuple;
  private boundLabelOffset: L.PointTuple;
  private appliedIconInfo: MarkerIconInfo;
  private iconClassList: string[];
  private moving = false;
  private markerIconSubscription: Subscription;
  private dragStart: () => void;
  private dragEnd: () => void;

  constructor(data: FormattedData<TbMapDatasource>,
              dsData: FormattedData<TbMapDatasource>[],
              protected settings: MarkersDataLayerSettings,
              protected dataLayer: TbMarkersDataLayer) {
    super(data, dsData, settings, dataLayer);
  }

  public isEditing() {
    return this.moving;
  }

  public isMounted(): boolean {
    return this.mounted;
  }

  public isRemoved(): boolean {
    return this.removed;
  }

  public isCullingPinned(): boolean {
    return this.selected || this.moving || !!this.tooltip?.isOpen();
  }

  public getLatLng(): L.LatLng {
    return this.marker.getLatLng();
  }

  public prepareMount() {
    if (this.visualsStale) {
      this.visualsStale = false;
      this.updateMarkerIcon(this.data, this.dataLayer.getMap().getData());
    }
  }

  public setMounted() {
    this.mounted = true;
  }

  public unmount() {
    if (this.dataLayer.isDragEnabled()) {
      this.disableDrag();
      this.removeItemClass('tb-draggable');
    }
    this.dataLayer.getDataLayerContainer().removeLayer(this.marker);
    this.mounted = false;
    if (this.marker.getTooltip()) {
      this.unbindLabel();
      this.labelContent = undefined;
      this.boundLabelOffset = undefined;
    }
    this.markerIconSubscription?.unsubscribe();
    this.visualsStale = true;
  }

  public editModeUpdated() {
    if (this.mounted) {
      super.editModeUpdated();
    }
  }

  public dragModeUpdated() {
    if (this.mounted) {
      super.dragModeUpdated();
    }
  }

  public deselect(cancel = false, force = false): boolean {
    const wasSelected = this.isSelected();
    const result = super.deselect(cancel, force);
    if (wasSelected && !this.isSelected()) {
      this.dataLayer.cullingPinReleased();
    }
    return result;
  }

  public updateBubblingMouseEvents() {
    this.marker.options.bubblingMouseEvents = !this.dataLayer.isEditMode();
  }

  public remove() {
    this.removed = true;
    this.markerIconSubscription?.unsubscribe();
    super.remove();
  }

  protected create(data: FormattedData<TbMapDatasource>, dsData: FormattedData<TbMapDatasource>[]): TbMarkerLayer {
    this.iconClassList = [];
    const location = this.dataLayer.dataProcessor.extractLocation(data, dsData);
    this.dragStart = this._dragStart.bind(this);
    this.dragEnd = this._dragEnd.bind(this);
    this.mounted = !this.dataLayer.isCullingSupported();
    this.visualsStale = false;
    const options = {
      icon: createPlaceholderMarkerIcon(),
      tbMarkerData: data,
      snapIgnore: !this.dataLayer.isSnappable(),
      bubblingMouseEvents: !this.dataLayer.isEditMode(),
      pane: this.dataLayer.getMarkersPane()
    };
    const renderer = this.dataLayer.getCanvasRenderer();
    this.marker = renderer ? new TbCanvasIconMarker(location, {...options, renderer}) : L.TB.flatMarker(location, options);
    if (this.mounted) {
      this.updateMarkerIcon(data, dsData);
    } else {
      this.visualsStale = true;
    }
    this.marker.on('popupclose', () => this.dataLayer.cullingPinReleased());
    return this.marker;
  }

  protected unbindLabel() {
    this.marker.unbindTooltip();
  }

  protected bindLabel(content: L.Content): void {
    this.marker.bindTooltip(L.TB.labelTooltip(content, { className: 'tb-marker-label', permanent: true, direction: 'top', offset: this.labelOffset }));
  }

  protected updateLabel(data: FormattedData<TbMapDatasource>, dsData: FormattedData<TbMapDatasource>[]) {
    if (this.settings.label.show) {
      const content = this.createLabelContent(data, dsData);
      const offsetChanged = !isEqual(this.boundLabelOffset, this.labelOffset);
      if (this.marker.getTooltip() && !offsetChanged) {
        if (content !== this.labelContent) {
          this.marker.setTooltipContent(content);
        }
      } else {
        this.unbindLabel();
        this.bindLabel(content);
      }
      this.labelContent = content;
      this.boundLabelOffset = this.labelOffset;
    }
  }

  protected doUpdate(data: FormattedData<TbMapDatasource>, dsData: FormattedData<TbMapDatasource>[]): void {
    this.marker.options.tbMarkerData = data;
    this.updateMarkerLocation(data, dsData);
    this.updateTooltip(data, dsData);
    if (this.mounted) {
      this.updateMarkerIcon(data, dsData);
    } else {
      this.markerIconSubscription?.unsubscribe();
      this.visualsStale = true;
    }
  }

  protected doInvalidateCoordinates(data: FormattedData<TbMapDatasource>, dsData: FormattedData<TbMapDatasource>[]): void {
    this.updateMarkerLocation(data, dsData);
  }

  protected addItemClass(clazz: string): void {
    if (!this.iconClassList.includes(clazz)) {
      this.iconClassList.push(clazz);
      this.marker.options.icon.options.className = this.updateIconClasses(this.marker.options.icon.options.className);
      if ((this.marker as any)._icon) {
        L.DomUtil.addClass((this.marker as any)._icon, clazz);
      }
    }
  }

  protected removeItemClass(clazz: string): void {
    const index = this.iconClassList.indexOf(clazz);
    if (index !== -1) {
      this.iconClassList.splice(index, 1);
      this.marker.options.icon.options.className = this.updateIconClasses(this.marker.options.icon.options.className, clazz);
      if ((this.marker as any)._icon) {
        L.DomUtil.removeClass((this.marker as any)._icon, clazz);
      }
    }
  }

  protected enableDrag(): void {
    if (!(this.marker instanceof L.Marker)) {
      return;
    }
    this.marker.options.draggable = true;
    this.marker.dragging?.enable();
    if (!this.settings.markerClustering?.enable) {
      this.marker.pm.setOptions({
        snappable: this.dataLayer.isSnappable()
      });
      this.marker.pm.enableLayerDrag();
    }
    const evtPrefix = this.settings.markerClustering?.enable ? '' : 'pm:';
    this.marker.on(evtPrefix + 'dragstart', this.dragStart);
    this.marker.on(evtPrefix + 'dragend', this.dragEnd);
  }

  protected disableDrag(): void {
    if (!(this.marker instanceof L.Marker)) {
      return;
    }
    this.marker.options.draggable = false;
    this.marker.dragging?.disable();
    if (!this.settings.markerClustering?.enable) {
      this.marker.pm.disableLayerDrag();
    }
    const evtPrefix = this.settings.markerClustering?.enable ? '' : 'pm:';
    this.marker.off(evtPrefix + 'dragstart', this.dragStart);
    this.marker.off(evtPrefix + 'dragend', this.dragEnd);
  }

  protected removeDataItemTitle(): string {
    return this.dataLayer.getCtx().translate.instant('widgets.maps.data-layer.marker.remove-marker-for', {entityName: this.data.entityName});
  }

  protected removeDataItem(): Observable<any> {
    return this.dataLayer.saveMarkerLocation(this.data, null);
  }

  private _dragStart() {
    this.moving = true;
  }

  private _dragEnd() {
    this.saveMarkerLocation();
    this.moving = false;
    this.dataLayer.cullingPinReleased();
  }

  private saveMarkerLocation() {
    const location = this.marker.getLatLng();
    this.dataLayer.saveMarkerLocation(this.data, location).subscribe();
    this.markDataStale();
  }

  private updateMarkerLocation(data: FormattedData<TbMapDatasource>, dsData: FormattedData<TbMapDatasource>[]) {
    const location = this.dataLayer.dataProcessor.extractLocation(data, dsData);
    if (!this.marker.getLatLng().equals(location) && !this.moving) {
      this.marker.setLatLng(location);
    }
  }

  private updateMarkerIcon(data: FormattedData<TbMapDatasource>, dsData: FormattedData<TbMapDatasource>[]) {
    this.markerIconSubscription?.unsubscribe();
    this.markerIconSubscription = this.dataLayer.dataProcessor.createMarkerIcon(data, dsData).subscribe(
      (iconInfo) => {
        if (!isSameMarkerIcon(this.appliedIconInfo, iconInfo)) {
          let icon: L.Icon | L.DivIcon;
          const options = deepClone(iconInfo.icon.options);
          options.className = this.updateIconClasses(options.className);
          if (iconInfo.icon instanceof L.DivIcon) {
            icon = L.divIcon(options);
          } else {
            icon = L.icon(options as L.IconOptions);
          }
          this.marker.setIcon(icon);
          this.appliedIconInfo = iconInfo;
          const anchor = options.iconAnchor;
          if (anchor && Array.isArray(anchor)) {
            this.labelOffset = [iconInfo.size[0] / 2 - anchor[0], 10 - anchor[1]];
          } else {
            this.labelOffset = [0, -iconInfo.size[1] * this.dataLayer.markerOffset[1] + 10];
          }
          this.editModeUpdated();
        }
        this.updateLabel(data, dsData);
      }
    );
  }

  private updateIconClasses(className: string, toRemove?: string): string {
    const classes: string[] = [];
    if (className?.length) {
      classes.push(...className.split(' '));
    }
    if (toRemove?.length) {
      const index = classes.indexOf(toRemove);
      if (index !== -1) {
        classes.splice(index, 1);
      }
    }
    this.iconClassList.forEach(clazz => {
      if (!classes.includes(clazz)) {
        classes.push(clazz);
      }
    });
    return classes.join(' ');
  }
}

export class TbMarkersDataLayer extends TbLatestMapDataLayer<MarkersDataLayerSettings, TbMarkersDataLayer> {

  public dataProcessor: MarkerDataProcessor;

  public markerOffset: L.LatLngTuple;
  public tooltipOffset: L.LatLngTuple;

  private markersClusterContainer: L.MarkerClusterGroup;
  private pendingClusterLayers = new Set<L.Layer>();
  private removedPendingClusterLayers = new Set<L.Layer>();
  private clusterMarkerColorFunction: CompiledTbFunction<ClusterMarkerColorFunction>;
  private readonly markersPane: string;
  private canvasRenderer: TbMarkersCanvasRenderer;
  private cullingScheduled = false;
  private cullingWasActive = false;
  private pendingMount = new Set<TbMarkerDataLayerItem>();
  private pendingMountFrame: number = null;
  private initialMountDone = false;
  private dataMountRequested = false;

  constructor(protected map: TbMap<any>,
              inputSettings: MarkersDataLayerSettings,
              markersLayerIndex: number) {
    super(map, inputSettings);
    this.markersPane = map.getMarkersPane(markersLayerIndex);
    if (this.markersClusterContainer) {
      L.Util.setOptions(this.markersClusterContainer, {clusterPane: this.markersPane});
    } else {
      if (isMarkersCanvasRenderingApplied(this.settings)) {
        this.canvasRenderer = new TbMarkersCanvasRenderer({pane: this.markersPane});
      }
      map.getMap().on('moveend zoomend resize', this.scheduleCulling, this);
      map.getMap().once('unload', this.onMapUnload, this);
    }
  }

  public getMarkersPane(): string {
    return this.markersPane;
  }

  public dataLayerType(): MapDataLayerType {
    return 'markers';
  }

  public placeItem(item: UnplacedMapDataItem, layer: L.Layer): void {
    if (layer instanceof L.Marker) {
      const position = layer.getLatLng();
      this.saveMarkerLocation(item.entity, position).subscribe(
        (converted) => {
          item.entity[this.settings.xKey.label] = converted.x;
          item.entity[this.settings.yKey.label] = converted.y;
          this.createItemFromUnplaced(item);
        }
      );
    } else {
      console.warn('Unable to place item, layer is not a marker.');
    }
  }

  public saveMarkerLocation(data: FormattedData<TbMapDatasource>, position: L.LatLng): Observable<{x: number; y: number}> {
    const converted = this.map.latLngToLocationData(position);
    const locationData = [
      {
        dataKey: this.settings.xKey,
        value: converted.x
      },
      {
        dataKey: this.settings.yKey,
        value: converted.y
      }
    ];
    return this.map.saveItemData(data.$datasource, locationData, this.settings.edit?.attributeScope).pipe(
      map(() => converted)
    );
  }

  protected createDataLayerContainer(): FeatureGroup {
    if (this.settings.markerClustering?.enable) {
      return this.createMarkersClusterContainer();
    } else {
      return super.createDataLayerContainer();
    }
  }

  protected getDataKeys(): DataKey[] {
    return [this.settings.xKey, this.settings.yKey];
  }

  protected allColorSettings(): DataLayerColorSettings[] {
    if (this.settings.markerType === MarkerType.shape) {
      return [this.settings.markerShape.color];
    } else if (this.settings.markerType === MarkerType.icon) {
      return [this.settings.markerIcon.color];
    }
    return [];
  }

  protected defaultBaseSettings(map: TbMap<any>): Partial<MarkersDataLayerSettings> {
    return defaultBaseMarkersDataLayerSettings(map.type());
  }

  protected doSetup(): Observable<void> {
    this.markerOffset = [
      isDefined(this.settings.markerOffsetX) ? this.settings.markerOffsetX : 0.5,
      isDefined(this.settings.markerOffsetY) ? this.settings.markerOffsetY : 1,
    ];
    this.tooltipOffset = [
      isDefined(this.settings.tooltip?.offsetX) ? this.settings.tooltip?.offsetX : 0,
      isDefined(this.settings.tooltip?.offsetY) ? this.settings.tooltip?.offsetY : -1,
    ];
    this.dataProcessor = new MarkerDataProcessor(this, this.settings, this.markerOffset, this.tooltipOffset);
    const setup$: Observable<void>[] = [this.dataProcessor.setup()];
    if (this.settings.markerClustering?.enable && this.settings.markerClustering.useClusterMarkerColorFunction) {
      setup$.push(
        parseTbFunction<ClusterMarkerColorFunction>(this.getCtx().http, this.settings.markerClustering.clusterMarkerColorFunction, ['data', 'childCount']).pipe(
          map((parsed) => {
            this.clusterMarkerColorFunction = parsed;
            return null;
          })
        )
      );
    }
    return forkJoin(setup$).pipe(map(() => null));
  }

  protected isValidLayerData(layerData: FormattedData<TbMapDatasource>): boolean {
    return !!this.dataProcessor.extractLocationData(layerData);
  }

  protected createLayerItem(data: FormattedData<TbMapDatasource>, dsData: FormattedData<TbMapDatasource>[]): TbMarkerDataLayerItem {
    return new TbMarkerDataLayerItem(data, dsData, this.settings, this);
  }

  protected layerItemsUpdated(updatedItems: TbLatestDataLayerItem<MarkersDataLayerSettings, TbMarkersDataLayer, TbMarkerLayer>[]) {
    if (this.settings.markerClustering?.enable) {
      this.markersClusterContainer.refreshClusters(updatedItems.map(item => item.getLayer() as L.Marker));
    } else {
      this.updateCulling(updatedItems as TbMarkerDataLayerItem[]);
    }
    super.layerItemsUpdated(updatedItems);
  }

  public removeItem(key: string): void {
    const item = this.layerItems.get(key) as TbMarkerDataLayerItem;
    if (item) {
      this.pendingMount.delete(item);
    }
    const layer = item?.getLayer();
    if (layer && this.pendingClusterLayers.has(layer)) {
      this.removedPendingClusterLayers.add(layer);
    }
    super.removeItem(key);
  }

  public getBounds(): L.LatLngBounds {
    if (this.isCullingSupported()) {
      const result = new L.LatLngBounds(null, null);
      this.layerItems.forEach(item => {
        const latLng = (item as TbMarkerDataLayerItem).getLatLng();
        if (latLng) {
          result.extend(latLng);
        }
      });
      return result;
    }
    let bounds = super.getBounds();
    if (this.pendingClusterLayers.size) {
      const result = new L.LatLngBounds(null, null);
      if (bounds.isValid()) {
        result.extend(bounds);
      }
      this.pendingClusterLayers.forEach(layer => {
        if (!this.removedPendingClusterLayers.has(layer)) {
          result.extend((layer as L.Marker).getLatLng());
        }
      });
      bounds = result;
    }
    return bounds;
  }

  protected addItemsToContainer(items: TbLatestDataLayerItem<MarkersDataLayerSettings, TbMarkersDataLayer, TbMarkerLayer>[]): void {
    if (this.settings.markerClustering?.enable) {
      const layers = items.map(item => item.getLayer() as L.Marker);
      if (this.settings.markerClustering.chunkedLoad && this.map.getMap().hasLayer(this.markersClusterContainer)) {
        layers.forEach(layer => this.pendingClusterLayers.add(layer));
      }
      try {
        this.markersClusterContainer.addLayers(layers);
      } catch (e) {
        console.warn(e);
      }
      items.forEach(item => item.onAddedToContainer());
    } else if (isMarkerCullingActive(false, this.layerItems.size)) {
      this.scheduleDataCulling();
    } else {
      this.mountItems(items as TbMarkerDataLayerItem[]);
      if (this.cullingWasActive) {
        this.scheduleCulling();
      }
    }
  }

  public updateData(dsData: FormattedData<TbMapDatasource>[]) {
    super.updateData(dsData);
    this.checkCullingThreshold();
  }

  public updateDataChanges(changedData: FormattedData<TbMapDatasource>[], dsData: FormattedData<TbMapDatasource>[]) {
    super.updateDataChanges(changedData, dsData);
    this.checkCullingThreshold();
  }

  public invalidateCoordinates(): void {
    super.invalidateCoordinates();
    if (this.isCullingSupported()) {
      this.scheduleCulling();
    }
  }

  public isCullingSupported(): boolean {
    return !this.settings.markerClustering?.enable;
  }

  public getCanvasRenderer(): TbMarkersCanvasRenderer {
    return this.canvasRenderer;
  }

  protected onDataLayerEnabled(): void {
    super.onDataLayerEnabled();
    if (this.isCullingSupported()) {
      this.updateCulling(undefined, this.consumeDataMountRequest());
    }
  }

  public cullingPinReleased() {
    if (this.cullingWasActive) {
      this.scheduleCulling();
    }
  }

  private onMapUnload() {
    this.map.getMap().off('moveend zoomend resize', this.scheduleCulling, this);
    this.cancelPendingMount();
  }

  private cancelPendingMount() {
    this.pendingMount.clear();
    if (this.pendingMountFrame !== null) {
      cancelAnimationFrame(this.pendingMountFrame);
      this.pendingMountFrame = null;
    }
  }

  private checkCullingThreshold() {
    if (this.isCullingSupported() && isMarkerCullingActive(false, this.layerItems.size) !== this.cullingWasActive) {
      this.scheduleDataCulling();
    }
  }

  private scheduleDataCulling() {
    this.dataMountRequested = true;
    this.scheduleCulling();
  }

  private scheduleCulling() {
    if (!this.cullingScheduled) {
      this.cullingScheduled = true;
      Promise.resolve().then(() => {
        this.cullingScheduled = false;
        const dataDriven = this.consumeDataMountRequest();
        if (isMarkerCullingMapAlive(this.map.getMap())) {
          this.updateCulling(undefined, dataDriven);
        }
      });
    }
  }

  private consumeDataMountRequest(): boolean {
    const requested = this.dataMountRequested;
    this.dataMountRequested = false;
    return requested;
  }

  private updateCulling(items?: TbMarkerDataLayerItem[], dataDriven = false) {
    const active = isMarkerCullingActive(false, this.layerItems.size);
    if (active !== this.cullingWasActive) {
      this.cullingWasActive = active;
      items = undefined;
    } else if (!active) {
      return;
    }
    const bounds = active && this.enabled ? markerCullingBounds(this.map.getMap()) : null;
    if (active && !bounds) {
      if (dataDriven) {
        this.dataMountRequested = true;
      }
      return;
    }
    const toMount: TbMarkerDataLayerItem[] = [];
    const toUnmount: TbMarkerDataLayerItem[] = [];
    const candidates = items ?? (Array.from(this.layerItems.values()) as TbMarkerDataLayerItem[]);
    for (const item of candidates) {
      const mount = shouldMountMarker(active, bounds, item.getLatLng(), item.isCullingPinned());
      if (!mount) {
        this.pendingMount.delete(item);
      }
      if (mount !== item.isMounted()) {
        (mount ? toMount : toUnmount).push(item);
      }
    }
    toUnmount.forEach(item => item.unmount());
    if (active) {
      this.enqueueMount(toMount, dataDriven);
      if (!items && !this.initialMountDone && this.hasMapSize()) {
        this.initialMountDone = true;
      }
    } else {
      this.cancelPendingMount();
      this.mountItems(toMount);
    }
  }

  private hasMapSize(): boolean {
    const size = this.map.getMap().getSize();
    return size.x > 0 && size.y > 0;
  }

  private enqueueMount(items: TbMarkerDataLayerItem[], dataDriven: boolean) {
    if (!items.length) {
      return;
    }
    if (dataDriven || !this.initialMountDone) {
      items.forEach(item => this.pendingMount.delete(item));
      this.mountItems(items);
      return;
    }
    const pinned: TbMarkerDataLayerItem[] = [];
    for (const item of items) {
      if (item.isCullingPinned()) {
        this.pendingMount.delete(item);
        pinned.push(item);
      } else {
        this.pendingMount.add(item);
      }
    }
    this.mountItems(pinned);
    if (this.pendingMount.size && this.pendingMountFrame === null) {
      this.pendingMountFrame = requestAnimationFrame(() => this.flushPendingMount());
    }
  }

  private flushPendingMount() {
    this.pendingMountFrame = null;
    if (!isMarkerCullingMapAlive(this.map.getMap())) {
      this.pendingMount.clear();
      return;
    }
    const start = performance.now();
    const iterator = this.pendingMount.values();
    while (this.pendingMount.size && performance.now() - start < MARKER_MOUNT_FRAME_BUDGET_MS) {
      const chunk: TbMarkerDataLayerItem[] = [];
      while (chunk.length < MARKER_MOUNT_CHUNK_SIZE) {
        const next = iterator.next();
        if (next.done) {
          break;
        }
        chunk.push(next.value);
      }
      if (!chunk.length) {
        break;
      }
      chunk.forEach(item => this.pendingMount.delete(item));
      this.mountItems(chunk.filter(item => !item.isRemoved() && !item.isMounted()));
    }
    if (this.pendingMount.size) {
      this.pendingMountFrame = requestAnimationFrame(() => this.flushPendingMount());
    }
  }

  private mountItems(items: TbMarkerDataLayerItem[]) {
    if (!items.length) {
      return;
    }
    this.initialMountDone = true;
    const container = this.getDataLayerContainer();
    items.forEach(item => item.prepareMount());
    for (const item of items) {
      try {
        container.addLayer(item.getLayer());
      } catch (e) {
        console.warn(e);
      }
      item.setMounted();
    }
    items.forEach(item => item.onAddedToContainer());
  }

  private onClusterLayerAdded(layer: L.Layer) {
    if (this.pendingClusterLayers.delete(layer) && this.removedPendingClusterLayers.delete(layer)) {
      Promise.resolve().then(() => this.markersClusterContainer.removeLayer(layer));
    }
  }

  private createMarkersClusterContainer(): L.FeatureGroup {
    const markerClusterOptions: L.MarkerClusterGroupOptions = {
      spiderfyOnMaxZoom: this.settings.markerClustering?.spiderfyOnMaxZoom,
      zoomToBoundsOnClick: this.settings.markerClustering?.zoomOnClick,
      showCoverageOnHover: this.settings.markerClustering?.showCoverageOnHover,
      removeOutsideVisibleBounds: this.settings.markerClustering?.lazyLoad,
      animate: this.settings.markerClustering?.zoomAnimation,
      chunkedLoading: this.settings.markerClustering?.chunkedLoad,
      snapIgnore: !this.settings.edit?.snappable
    };
    if (this.settings.markerClustering?.useClusterMarkerColorFunction) {
      markerClusterOptions.iconCreateFunction = (cluster) => {
        const childCount = cluster.getChildCount();
        const data = cluster.getAllChildMarkers().map(clusterMarker => clusterMarker.options.tbMarkerData);
        const markerColor: string = this.clusterMarkerColorFunction ?
          safeExecuteTbFunction(this.clusterMarkerColorFunction, [data, childCount]) : null;
        if (isDefinedAndNotNull(markerColor) && tinycolor(markerColor).isValid()) {
          const parsedColor = tinycolor(markerColor);
          const alpha = parsedColor.getAlpha();
          return L.divIcon({
            html: `<div style="background-color: ${parsedColor.setAlpha(alpha * 0.4).toRgbString()};" ` +
              `class="marker-cluster tb-cluster-marker-element">` +
              `<div style="background-color: ${parsedColor.setAlpha(alpha * 0.9).toRgbString()};"><span>` + childCount + '</span></div></div>',
            iconSize: new L.Point(40, 40),
            className: 'tb-cluster-marker-container'
          });
        } else {
          let c = ' marker-cluster-';
          if (childCount < 10) {
            c += 'small';
          } else if (childCount < 100) {
            c += 'medium';
          } else {
            c += 'large';
          }
          return new L.DivIcon({
            html: '<div><span>' + childCount + '</span></div>',
            className: 'marker-cluster' + c,
            iconSize: new L.Point(40, 40)
          });
        }
      }
    }
    if (this.settings.markerClustering?.maxClusterRadius && this.settings.markerClustering.maxClusterRadius > 0) {
      markerClusterOptions.maxClusterRadius = Math.floor(this.settings.markerClustering.maxClusterRadius);
    }
    if (this.settings.markerClustering?.maxZoom && this.settings.markerClustering.maxZoom >= 0 && this.settings.markerClustering.maxZoom < 19) {
      markerClusterOptions.disableClusteringAtZoom = Math.floor(this.settings.markerClustering.maxZoom);
    }
    this.markersClusterContainer = new L.MarkerClusterGroup(markerClusterOptions);
    this.markersClusterContainer.on('layeradd', (e: L.LayerEvent) => this.onClusterLayerAdded(e.layer));
    return this.markersClusterContainer;
  }

}
