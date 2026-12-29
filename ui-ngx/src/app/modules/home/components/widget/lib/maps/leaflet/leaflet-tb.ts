// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
import L, { TB } from 'leaflet';
import { guid, isDefinedAndNotNull, isNotEmptyStr } from '@core/utils';
import 'leaflet-providers';
import { GestureHandling } from 'leaflet-gesture-handling';
import { LngLat, Map as MapLibreGLMap, setWorkerUrl } from 'maplibre-gl';
import '@geoman-io/leaflet-geoman-free';
import { MarkerCluster, MarkerClusterGroup } from 'leaflet.markercluster';
import { MatIconRegistry } from '@angular/material/icon';
import { isSvgIcon, splitIconName } from '@shared/models/icon.models';
import { catchError, take } from 'rxjs/operators';
import { of } from 'rxjs';
import { WEBGL_ERROR_EVENT } from '@shared/models/widget/maps/map.models';

MarkerCluster.mergeOptions({ pmIgnore: true });
L.MarkerCluster = MarkerCluster;
L.MarkerClusterGroup = MarkerClusterGroup;
L.markerClusterGroup = (options?: L.MarkerClusterGroupOptions) => new MarkerClusterGroup(options);

const gestureProto = GestureHandling.prototype as any;
const originalHandleScroll = gestureProto._handleScroll;
gestureProto._enableInteractions = function(this: any) {
  this._map.dragging.enable();
  if (this._map.options.scrollWheelZoom) {
    this._map.scrollWheelZoom.enable();
  }
  if (this._map.tap) {
    this._map.tap.enable();
  }
};
gestureProto._handleScroll = function(this: any, e: Event) {
  if (!this._map.options.scrollWheelZoom) {
    return;
  }
  originalHandleScroll.call(this, e);
};

L.Map.addInitHook(function () {
  this._patterns = {};
});

L.Map.include({

  addPattern: function (pattern: Pattern) {
    const id = L.stamp(pattern);
    if (this._patterns[id]) {
      return pattern;
    }
    this._patterns[id] = pattern;
    this.whenReady(() => {
      pattern.onAdd(this);
    });
    return this;
  },

  removePattern: function (pattern: Pattern) {
    const id = L.stamp(pattern);
    if (!this._patterns[id]) {
      return this;
    }
    if (this._loaded) {
      pattern.onRemove(this);
    }
    delete this._patterns[id];

    if (this._loaded) {
      this.fire('patternremove', {pattern: pattern});
      pattern.fire('remove');
    }

    pattern._map = null;
    return this;
  },

  _initDefRoot: function () {
    if (!this._defRoot) {
      const renderer: L.Renderer = this.getRenderer(this);
      this._defRoot = Pattern.prototype._createElement('defs');
      ((renderer as any)._container).appendChild(this._defRoot);
    }
  }
});

L.SVG.include({
  _superUpdateStyle: (L.SVG.prototype as any)._updateStyle,

  _updateStyle: function (layer: L.Layer){
    this._superUpdateStyle(layer);
    const options: L.PathOptions = layer.options;
    if (options.fill && options.fillPattern) {
      ((layer as any)._path as SVGElement).setAttribute('fill', 'url(#' + L.stamp(options.fillPattern) + ")");
    }
  }
})

class SidebarControl extends L.Control<TB.SidebarControlOptions> implements L.TB.SidebarControl {

  private readonly sidebar: JQuery<HTMLElement>;

  private current = $();
  private currentButton = $();

  private map: L.Map;

  private buttonContainer: JQuery<HTMLElement>;

  constructor(options: TB.SidebarControlOptions) {
    super(options);
    this.sidebar = $('<div class="tb-map-sidebar"></div>');
    this.options.container.append(this.sidebar);
    const position = options?.position || 'topleft';
    if (['topleft', 'bottomleft'].includes(position)) {
      this.options.container.addClass('tb-sidebar-left');
    } else {
      this.options.container.addClass('tb-sidebar-right');
    }
  }

  addPane(pane: JQuery<HTMLElement>, button: JQuery<HTMLElement>): this {
    pane.hide().appendTo(this.sidebar);
    button.appendTo(this.buttonContainer);
    return this;
  }

  togglePane(pane: JQuery<HTMLElement>, button: JQuery<HTMLElement>) {
    const paneWidth = this.options?.paneWidth || 220;
    const position = this.options?.position || 'topleft';

    this.current.hide().trigger('hide');
    this.currentButton.removeClass('active');


    if (this.current === pane) {
      if (['topleft', 'bottomleft'].includes(position)) {
        this.map.panBy([-paneWidth, 0], { animate: false });
      }
      this.sidebar.hide();
      this.current = this.currentButton = $();
    } else {
      this.sidebar.show();
      if (['topleft', 'bottomleft'].includes(position) && !this.current.length) {
        this.map.panBy([paneWidth, 0], { animate: false });
      }
      this.current = pane;
      this.currentButton = button || $();
    }
    this.current.show().trigger('show');
    this.currentButton.addClass('active');
    this.map.invalidateSize({ pan: false, animate: false });
  }

  onAdd(map: L.Map): HTMLElement {
    this.buttonContainer = $("<div>")
    .attr('class', 'leaflet-bar');
    return this.buttonContainer[0];
  }

  addTo(map: L.Map): this {
    this.map = map;
    return super.addTo(map);
  }
}

class SidebarPaneControl<O extends TB.SidebarPaneControlOptions> extends L.Control<O> implements L.TB.SidebarPaneControl<O> {

  private button: JQuery<HTMLElement>;
  private $ui: JQuery<HTMLElement>;

  constructor(options: O) {
    super(options);
  }

  addTo(map: L.Map): this {

    this.button = $("<a>")
    .attr('class', 'tb-control-button')
    .attr('href', '#')
    .attr('role', 'button')
    .html('<div class="' + this.options.uiClass + '"></div>')
    .on('click', (e) => {
      this.toggle(e);
    });
    if (this.options.buttonTitle) {
      this.button.attr('title', this.options.buttonTitle);
    }

    this.$ui = $('<div>')
        .attr('class', this.options.uiClass);

    $('<div class="tb-layers-title-container">')
    .appendTo(this.$ui)
    .append($('<div class="tb-layers-title">')
    .text(this.options.paneTitle))
    .append($('<div>')
    .append($('<button type="button" class="tb-button-close mdc-icon-button mat-mdc-icon-button">' +
      '<span class="mat-mdc-button-persistent-ripple mdc-icon-button__ripple"></span>' +
      '<span class="material-icons">close</span>' +
      '</button>')
    .attr('aria-label', 'Close')
    .bind('click', (e) => {
      this.toggle(e);
    })));

    this.options.sidebar.addPane(this.$ui, this.button);

    this.onAddPane(map, this.button, this.$ui, (e) => {
      this.toggle(e);
    });

    return this;
  }

  public onAddPane(map: L.Map, button: JQuery<HTMLElement>, $ui: JQuery<HTMLElement>, toggle: (e: JQuery.MouseEventBase) => void) {}

  private toggle(e: JQuery.MouseEventBase) {
    e.stopPropagation();
    e.preventDefault();
    if (!this.button.hasClass("disabled")) {
      this.options.sidebar.togglePane(this.$ui, this.button);
    }
  }
}

class LayersControl extends SidebarPaneControl<TB.LayersControlOptions> implements L.TB.LayersControl {
  constructor(options: TB.LayersControlOptions) {
    super(options);
  }

  public onAddPane(map: L.Map, button: JQuery<HTMLElement>, $ui: JQuery<HTMLElement>, toggle: (e: JQuery.MouseEventBase) => void) {
    const paneId = guid();
    const layers = this.options.layers;
    const baseSection = $("<div>")
    .attr('class', 'tb-layers-container')
    .appendTo($ui);

    layers.forEach((layerData, i) => {
      const id = `map-ui-layer-${paneId}-${i}`;
      const buttonContainer = $('<div class="tb-layer-card">')
      .appendTo(baseSection);
      const mapContainer = $('<div class="tb-layer-map">')
      .appendTo(buttonContainer);
      const input = $('<input type="radio" class="tb-layer-button" name="layer">')
      .prop('id', id)
      .prop('checked', map.hasLayer(layerData.layer))
      .appendTo(buttonContainer);

      const item = $('<label class="tb-layer-label">')
      .prop('for', id)
      .append($('<span>').append(layerData.title))
      .appendTo(buttonContainer);

      map.whenReady(() => {

        const miniMap = L.map(mapContainer[0], { attributionControl: false, zoomControl: false, keyboard: false })
        .addLayer(layerData.mini);

        miniMap.dragging.disable();
        miniMap.touchZoom.disable();
        miniMap.doubleClickZoom.disable();
        miniMap.scrollWheelZoom.disable();

        const moved = () => {
          miniMap.setView(map.getCenter(), Math.max(map.getZoom() - 2, 0));
        };

        const shown = () => {
          miniMap.invalidateSize();
          miniMap.setView(map.getCenter(), Math.max(map.getZoom() - 2, 0), { animate: false });
          map.on('moveend', moved);
        };

        $ui.on('show', shown);
        $ui.on('hide', () => {
          map.off('moveend', moved);
        })
      });


      input.on('click', (e: JQuery.MouseEventBase) => {
        e.stopPropagation();
        if (!map.hasLayer(layerData.layer)) {
          map.addLayer(layerData.layer);
          map.attributionControl.setPrefix(layerData.attributionPrefix);
          layers.forEach((other) => {
            if (other.layer !== layerData.layer) {
              map.removeLayer(other.layer);
            }
          });
          map.fire('baselayerchange', { layer: layerData.layer });
        }
      });

      item.on('dblclick', (e) => {
        toggle(e);
      });

      map.on('layeradd layerremove', function () {
        input.prop('checked', map.hasLayer(layerData.layer));
      });
    });
  }
}

class GroupsControl extends SidebarPaneControl<TB.GroupsControlOptions> implements L.TB.GroupsControl {
  constructor(options: TB.GroupsControlOptions) {
    super(options);
  }

  public onAddPane(map: L.Map, _button: JQuery<HTMLElement>, $ui: JQuery<HTMLElement>, _toggle: (e: JQuery.MouseEventBase) => void) {
    const paneId = guid();
    const groups = this.options.groups;
    const baseSection = $("<div>")
    .attr('class', 'tb-layers-container')
    .appendTo($ui);

    groups.forEach((groupData, i) => {
      const id = `map-group-layer-${paneId}-${i}`;
      const checkBoxContainer = $('<div class="tb-group-checkbox">')
      .appendTo(baseSection);
      const input = $('<input type="checkbox" class="tb-group-button" name="group">')
      .prop('id', id)
      .prop('checked', groupData.enabled)
      .appendTo(checkBoxContainer);

      $('<label class="tb-group-label">')
      .prop('title', groupData.title)
      .prop('for', id)
      .append($('<span>').append(groupData.title))
      .appendTo(checkBoxContainer);
      input.on('click', (e: JQuery.MouseEventBase) => {
        e.stopPropagation();
        groupData.enabled = !groupData.enabled;
        let changed = false;
        groupData.dataLayers.forEach(
          (dl) => {
            changed = dl.toggleGroup(groupData.group) || changed;
          }
        );
        if (changed) {
          map.fire('layergroupchange', {group: groupData});
        }
      });

      map.on('layeradd layerremove', function () {
        input.prop('checked', groupData.enabled);
      });
    });
  }
}

class TopToolbarButton implements L.TB.TopToolbarButton {
  private readonly button: JQuery<HTMLElement>;
  private active = false;
  private disabled = false;
  private _onClick: (e: MouseEvent, button: TopToolbarButton) => void;

  constructor(private readonly options: TB.TopToolbarButtonOptions,
              private readonly iconRegistry: MatIconRegistry) {
    const iconElement = $('<div class="tb-control-button-icon"></div>');
    const setIcon = isNotEmptyStr(this.options.icon);
    const setTitle = isNotEmptyStr(this.options.title);
    this.button = $("<a>")
    .attr('class', 'tb-control-button tb-control-text-button')
    .attr('href', '#')
    .attr('role', 'button');
    if (setIcon) {
      this.button.append(iconElement);
      this.loadIcon(iconElement);
    }
    if (setTitle) {
      this.button.append(`<div class="tb-control-text">${this.options.title}</div>`);
    }
    this.button.css('--tb-map-control-color', this.options.color);
    this.button.css('--tb-map-control-active-color', this.options.color);
    this.button.css('--tb-map-control-hover-background-color', this.options.color);
    if (setIcon && !setTitle) {
      this.button.css('padding', 0);
    } else if (!setIcon && setTitle) {
      this.button.css('padding-left', '14px');
    }
    this.button.on('click', (e) => {
      e.stopPropagation();
      e.preventDefault();
      if (this._onClick) {
        this._onClick(e.originalEvent, this);
      }
    });
  }

  onClick(onClick: (e: MouseEvent, button: TopToolbarButton) => void): void {
   this._onClick = onClick;
  }

  private loadIcon(iconElement: JQuery<HTMLElement>) {
    iconElement.addClass(this.iconRegistry.getDefaultFontSetClass());

    if (!isSvgIcon(this.options.icon)) {
      iconElement.addClass('material-icon-font');
      iconElement.text(this.options.icon);
      return;
    }

    const [namespace, iconName] = splitIconName(this.options.icon);
    this.iconRegistry
      .getNamedSvgIcon(iconName, namespace)
      .pipe(
        take(1),
        catchError((err: Error) => {
          console.log(`Error retrieving icon ${namespace}:${iconName}! ${err.message}`)
          return of(null);
        })
      )
      .subscribe({
        next: (svg) => {
          iconElement.append(svg);
          svg.style.height = '24px';
          svg.style.width = '24px';
        }
      });
  }

  setActive(active: boolean): void {
    if (this.active !== active) {
      this.active = active;
      if (this.active) {
        L.DomUtil.addClass(this.button[0], 'active');
      } else {
        L.DomUtil.removeClass(this.button[0], 'active');
      }
    }
  }

  isActive(): boolean {
    return this.active;
  }

  setDisabled(disabled: boolean): void {
    if (this.disabled !== disabled) {
      this.disabled = disabled;
      if (this.disabled) {
        L.DomUtil.addClass(this.button[0], 'leaflet-disabled');
        this.button[0].setAttribute('aria-disabled', 'true');
      } else {
        L.DomUtil.removeClass(this.button[0], 'leaflet-disabled');
        this.button[0].setAttribute('aria-disabled', 'false');
      }
    }
  }

  isDisabled(): boolean {
    return this.disabled;
  }

  getButtonElement(): JQuery<HTMLElement> {
    return this.button;
  }
}

class ToolbarButton implements L.TB.ToolbarButton {
  private readonly id: string;
  private readonly button: JQuery<HTMLElement>;
  private active = false;
  private disabled = false;

  constructor(private readonly options: TB.ToolbarButtonOptions) {
    this.id = options.id;
    const buttonText = this.options.showText ? this.options.title : null;
    this.button = $("<a>")
    .attr('class', 'tb-control-button')
    .attr('href', '#')
    .attr('role', 'button')
    .html('<div class="'+this.options.iconClass+'"></div>' + (buttonText ? `<div class="tb-control-text">${buttonText}</div>` : ''));
    if (this.options.showText) {
      L.DomUtil.addClass(this.button[0], 'tb-control-text-button');
    } else {
      this.button.attr('title', this.options.title);
    }

    this.button.on('click', (e) => {
      e.stopPropagation();
      e.preventDefault();
      this.options.click(e.originalEvent, this);
    });
  }

  setActive(active: boolean): void {
    if (this.active !== active) {
      this.active = active;
      if (this.active) {
        L.DomUtil.addClass(this.button[0], 'active');
      } else {
        L.DomUtil.removeClass(this.button[0], 'active');
      }
    }
  }

  isActive(): boolean {
    return this.active;
  }

  setDisabled(disabled: boolean): void {
    if (this.disabled !== disabled) {
      this.disabled = disabled;
      if (this.disabled) {
        L.DomUtil.addClass(this.button[0], 'leaflet-disabled');
        this.button[0].setAttribute('aria-disabled', 'true');
      } else {
        L.DomUtil.removeClass(this.button[0], 'leaflet-disabled');
        this.button[0].setAttribute('aria-disabled', 'false');
      }
    }
  }

  isDisabled(): boolean {
    return this.disabled;
  }

  getId(): string {
    return this.id;
  }

  getButtonElement(): JQuery<HTMLElement> {
    return this.button;
  }
}

class TopToolbarControl implements L.TB.TopToolbarControl {

  private readonly toolbarElement: JQuery<HTMLElement>;
  private buttons: Array<TopToolbarButton> = [];

  constructor(private readonly options: TB.TopToolbarControlOptions) {
    const controlContainer = $('.leaflet-control-container', this.options.mapElement);
    this.toolbarElement = $('<div class="tb-map-top-toolbar leaflet-top"></div>');
    this.toolbarElement.appendTo(controlContainer);
  }

  toolbarButton(options: TB.TopToolbarButtonOptions): TopToolbarButton {
    const button = new TopToolbarButton(options, this.options.iconRegistry);
    const buttonContainer = $('<div class="leaflet-bar leaflet-control"></div>');
    button.getButtonElement().appendTo(buttonContainer);
    buttonContainer.appendTo(this.toolbarElement);
    this.buttons.push(button);
    return button;
  }

  setDisabled(disabled: boolean): void {
    this.buttons.forEach(button => {
      if (!button.isActive()) {
        button.setDisabled(disabled);
      }
    });
  }
}

class ToolbarControl extends L.Control<L.ControlOptions> implements L.TB.ToolbarControl {

  private buttonContainer: JQuery<HTMLElement>;

  constructor(options: L.ControlOptions) {
    super(options);
  }

  toolbarButton(options: TB.ToolbarButtonOptions): ToolbarButton {
    const button = new ToolbarButton(options);
    button.getButtonElement().appendTo(this.buttonContainer);
    return button;
  }

  onAdd(map: L.Map): HTMLElement {
    this.buttonContainer = $("<div>")
    .attr('class', 'leaflet-bar');
    return this.buttonContainer[0];
  }

  addTo(map: L.Map): this {
    return super.addTo(map);
  }

}

class BottomToolbarControl implements L.TB.BottomToolbarControl {

  private readonly buttonContainer: JQuery<HTMLElement>;
  private toolbarButtons: ToolbarButton[] = [];

  container: HTMLElement;

  constructor(private readonly options: TB.BottomToolbarControlOptions) {
    const controlContainer = $('.leaflet-control-container', options.mapElement);
    const toolbar = $('<div class="tb-map-bottom-toolbar leaflet-bottom"></div>');
    toolbar.appendTo(controlContainer);
    this.buttonContainer = $('<div class="leaflet-bar leaflet-control"></div>');
    this.buttonContainer.appendTo(toolbar);
    this.container = this.buttonContainer[0];
  }

  getButton(id: string): ToolbarButton {
    return this.toolbarButtons.find(b => b.getId() === id);
  }

  open(buttons: TB.ToolbarButtonOptions[], showCloseButton = true): void {

    this.toolbarButtons.length = 0;

    buttons.forEach(buttonOption => {
      const button = new ToolbarButton(buttonOption);
      this.toolbarButtons.push(button);
      button.getButtonElement().appendTo(this.container);
    });

    if (showCloseButton) {
      const closeButton = $("<a>")
      .attr('class', 'tb-control-button')
      .attr('href', '#')
      .attr('role', 'button')
      .attr('title', this.options.closeTitle)
      .html('<div class="tb-close"></div>');

      closeButton.on('click', (e) => {
        e.stopPropagation();
        e.preventDefault();
        this.close();
      });
      closeButton.appendTo(this.buttonContainer);
    }
  }

  close(): void {
    if (this.options.onClose) {
      if (this.options.onClose()) {
        this.buttonContainer.empty();
      }
    } else {
      this.buttonContainer.empty();
    }
  }

}

class Pattern extends L.Evented implements L.TB.Pattern {

  _map: L.Map;
  _dom: SVGPatternElement & HTMLElement;

  private options: L.TB.PatternOptions = {
    x: 0,
    y: 0,
    width: 8,
    height: 8,
    patternUnits: 'userSpaceOnUse',
    patternContentUnits: 'userSpaceOnUse'
  };
  private _elements: {[id: string]: PatternElement} = {};

  constructor(options: L.TB.PatternOptions) {
    super();
    this.options = {...this.options, ...options};
  }

  onAdd(map: L.Map): void {
    this._map = map;
    this._map._initDefRoot();

    this._initDom();

    for (const i in this._elements) {
      this._elements[i].onAdd(this);
    }

    this._addElements();
    this._addDom();
    this.redraw();
    this.fire('add');
    this._map.fire('patternadd', {pattern: this});
  }

  onRemove(_map: L.Map): void {
    this._removeDom();
  }

  redraw(): this {
    if (this._map) {
      this._update();
      for (const i in this._elements) {
        this._elements[i].redraw();
      }
    }
    return this;
  }

  setStyle(style: L.TB.PatternOptions): this {
    L.setOptions(this, style);
    if (this._map) {
      this._updateStyle();
      this.redraw();
    }
    return this;
  }

  addTo(map: L.Map): this {
    map.addPattern(this);
    return this;
  }

  remove(): this {
    return this.removeFrom(this._map);
  }

  removeFrom(map: L.Map): this {
    if (map) {
      map.removePattern(this);
    }
    return this;
  }

  addElement(element: PatternElement): PatternElement | undefined {
    const id = L.stamp(element);
    if (this._elements[id]) {
      return element;
    }
    this._elements[id] = element;
    element.onAdd(this);
  }

  _createElement<E extends SVGElement> (name: string): E {
    return document.createElementNS("http://www.w3.org/2000/svg", name) as E;
  }

  _initDom(): void {
    this._dom = this._createElement('pattern');
    if (this.options.className) {
      L.DomUtil.addClass(this._dom, this.options.className);
    }
    this._updateStyle();
  }

  _addDom(): void {
    this._map._defRoot.appendChild(this._dom);
  }

  _removeDom(): void {
    L.DomUtil.remove(this._dom);
  }

  _updateStyle(): void {
    const dom = this._dom;
    const options = this.options;
    if (!dom) { return; }
    dom.setAttribute('id', `${L.stamp(this)}`);
    dom.setAttribute('x', `${options.x}`);
    dom.setAttribute('y', `${options.y}`);
    dom.setAttribute('width', `${options.width}`);
    dom.setAttribute('height', `${options.height}`);
    dom.setAttribute('patternUnits', options.patternUnits);
    dom.setAttribute('patternContentUnits', options.patternContentUnits);

    if (options.patternTransform || options.angle) {
      let transform = options.patternTransform ? options.patternTransform + " " : "";
      transform += options.angle ?  "rotate(" + options.angle + ") " : "";
      dom.setAttribute('patternTransform', transform);
    } else {
      dom.removeAttribute('patternTransform');
    }
    if (options.viewBox) {
      dom.setAttribute('viewBox', options.viewBox.join(' '));
    } else {
      dom.removeAttribute('viewBox');
    }
    if (options.preserveAspectRatioAlign) {
      let preserveAspectRatioValue = options.preserveAspectRatioAlign;
      if (preserveAspectRatioValue !== 'none' && options.preserveAspectRatioMeetOrSlice) {
        preserveAspectRatioValue += (' ' + options.preserveAspectRatioMeetOrSlice);
      }
      dom.setAttribute('preserveAspectRatio', preserveAspectRatioValue);
    } else {
      dom.removeAttribute('preserveAspectRatio');
    }

    for (const i in this._elements) {
      this._elements[i]._updateStyle();
    }
  }

  protected _addElements() {};
  protected _update() {};

}

abstract class PatternElement<O extends L.TB.PatternElementOptions = L.TB.PatternElementOptions> extends L.Class implements L.TB.PatternElement {

  protected options: O;

  protected _pattern: Pattern;
  protected _dom: SVGElement & HTMLElement;

  protected constructor(options: L.TB.PatternElementOptions) {
    super();
    this.options = {...this._defaultOptions(), ...options};
  }

  onAdd(pattern: Pattern): void {
    this._pattern = pattern;
    if (this._pattern._dom) {
      this._initDom();
      this._addDom();
    }
  }

  addTo(pattern: Pattern): this {
    pattern.addElement(this);
    return this;
  }

  redraw(): this {
    if (this._pattern) {
      this._updateElement();
    }
    return this;
  }

  setStyle(style: L.TB.PatternElementOptions): this {
    L.setOptions(this, style);
    if (this._pattern) {
      this._updateStyle();
    }
    return this;
  }

  _createElement<E extends SVGElement> (name: string): E {
    return document.createElementNS("http://www.w3.org/2000/svg", name) as E;
  }

  _initDomElement(type: string): void {
    this._dom = this._createElement(type);
    if (this.options.className) {
      L.DomUtil.addClass(this._dom, this.options.className);
    }
    this._updateStyle();
  }

  _addDom(): void {
    this._pattern._dom.appendChild(this._dom);
  }

  _updateStyle(): void {}

  protected _initDom() {}
  protected _updateElement() {}

  protected abstract _defaultOptions(): O;
}

const defaultPatternShapeOptions: L.TB.PatternShapeOptions = {
  stroke: true,
  color: '#3388ff',
  weight: 3,
  opacity: 1,
  lineCap: 'round',
  lineJoin: 'round',
  fillOpacity: 0.2,
  fillRule: 'evenodd'
};


abstract class PatternShape<O extends L.TB.PatternShapeOptions> extends PatternElement<O> implements L.TB.PatternShape {

  protected constructor(options: O) {
    super(options);
  }

  _updateStyle(): void {
    const dom = this._dom;
    const options = this.options;
    if (!dom) { return; }
    if (options.stroke) {
      dom.setAttribute('stroke', options.color);
      dom.setAttribute('stroke-opacity', `${options.opacity}`);
      dom.setAttribute('stroke-width', `${options.weight}`);
      dom.setAttribute('stroke-linecap', options.lineCap);
      dom.setAttribute('stroke-linejoin', options.lineJoin);

      if (options.dashArray) {
        dom.setAttribute('stroke-dasharray', options.dashArray.join(' '));
      } else {
        dom.removeAttribute('stroke-dasharray');
      }

      if (options.dashOffset) {
        dom.setAttribute('stroke-dashoffset', `${options.dashOffset}`);
      } else {
        dom.removeAttribute('stroke-dashoffset');
      }
    } else {
      dom.setAttribute('stroke', 'none');
    }

    if (options.fill) {
      if (options.fillPattern) {
        dom.setAttribute('fill', 'url(#' + L.stamp(options.fillPattern) + ")");
      }
      else {
        dom.setAttribute('fill', options.fillColor || options.color);
      }
      dom.setAttribute('fill-opacity', `${options.fillOpacity}`);
      dom.setAttribute('fill-rule', options.fillRule || 'evenodd');
    } else {
      dom.setAttribute('fill', 'none');
    }
    dom.setAttribute('pointer-events', options.pointerEvents || (options.interactive ? 'visiblePainted' : 'none'));
  }
}

class PatternRect extends PatternShape<L.TB.PatternRectOptions> implements L.TB.PatternRect {

  constructor(options: L.TB.PatternRectOptions) {
    super(options);
  }

  protected _initDom() {
    this._initDomElement('rect');
  }

  protected _updateElement() {
    if (!this._dom) { return; }
    this._dom.setAttribute('x', `${this.options.x}`);
    this._dom.setAttribute('y', `${this.options.y}`);
    this._dom.setAttribute('width', `${this.options.width}`);
    this._dom.setAttribute('height', `${this.options.height}`);
    if (this.options.rx) { this._dom.setAttribute('rx', `${this.options.rx}`); }
    if (this.options.ry) { this._dom.setAttribute('ry', `${this.options.ry}`); }
  }

  protected _defaultOptions(): L.TB.PatternRectOptions {
    return {
      x: 0,
      y: 0,
      width: 10,
      height: 10,
      ...defaultPatternShapeOptions
    };
  }
}

class PatternPath extends PatternShape<L.TB.PatternPathOptions> implements L.TB.PatternPath {

  constructor(options: L.TB.PatternPathOptions) {
    super(options);
  }

  protected _initDom() {
    this._initDomElement('path');
  }

  protected _updateElement() {
    if (!this._dom) { return; }
    this._dom.setAttribute('d', this.options.d);
  }

  protected _defaultOptions(): L.TB.PatternPathOptions {
    return {...defaultPatternShapeOptions};
  }
}

class PatternImage extends PatternElement<L.TB.PatternImageOptions> implements L.TB.PatternImage {

  constructor(options: TB.PatternImageOptions) {
    super(options);
  }

  protected _initDom() {
    this._initDomElement('image');
  }

  _updateStyle(): void {
    const dom = this._dom;
    const options = this.options;
    if (!dom) { return; }
    this._dom.setAttribute('href', options.imageUrl);
    this._dom.setAttribute('opacity', isDefinedAndNotNull(options.opacity) ? `${options.opacity}` : '1');
    this._dom.setAttribute('x', '0');
    this._dom.setAttribute('y', '0');
    this._dom.setAttribute('width', `${options.width}`);
    this._dom.setAttribute('height', `${options.height}`);
    if (options.preserveAspectRatioAlign) {
      let preserveAspectRatioValue = options.preserveAspectRatioAlign;
      if (preserveAspectRatioValue !== 'none' && options.preserveAspectRatioMeetOrSlice) {
        preserveAspectRatioValue += (' ' + options.preserveAspectRatioMeetOrSlice);
      }
      dom.setAttribute('preserveAspectRatio', preserveAspectRatioValue);
    } else {
      dom.removeAttribute('preserveAspectRatio');
    }
    const transforms: string[] = [];
    if (options.angle) {
      transforms.push(`rotate(${options.angle})`);
    }
    if (options.scale && options.scale !== 1) {
      transforms.push(`scale(${options.scale})`);
    }
    if (transforms.length) {
      this._dom.setAttribute('transform', transforms.join(' '));
      this._dom.setAttribute('transform-origin', `${options.width/2} ${options.height/2}`);
    }
  }

  protected _defaultOptions(): L.TB.PatternImageOptions {
    return {
      imageUrl: '',
      width: 0,
      height: 0
    };
  }
}

const tooltipProto = L.Tooltip.prototype as any;

const setFlatPosition = (el: HTMLElement, point: L.Point) => {
  (el as any)._leaflet_pos = point;
  el.style.transform = `translate(${point.x}px, ${point.y}px)`;
};

const LABEL_DIRECTIONS: {[direction: string]: [number, number]} = {
  top: [0.5, 1],
  bottom: [0.5, 0],
  center: [0.5, 0.5],
  right: [0, 0.5],
  left: [1, 0.5]
};

class LabelTooltip extends L.Tooltip implements L.TB.LabelTooltip {

  declare _content: L.Content;

  private labelDirection: string;
  private contentBatcher: LabelContentBatcher;

  onAdd(map: L.Map): this {
    labelsPaneBackdrop(map, this.getPane());
    this.contentBatcher = labelContentBatcher(this.getPane());
    this.contentBatcher.add(this);
    return super.onAdd(map);
  }

  setContent(content: L.Content): this {
    if (this.contentBatcher?.isBatching()) {
      this._content = content;
      this.contentBatcher.contentChanged(this);
      return this;
    }
    return super.setContent(content);
  }

  onRemove(map: L.Map): this {
    this.contentBatcher?.remove(this);
    this.contentBatcher = null;
    const fadeAnimated = (map as any)._fadeAnimated;
    (map as any)._fadeAnimated = false;
    try {
      return super.onRemove(map);
    } finally {
      (map as any)._fadeAnimated = fadeAnimated;
    }
  }

  _animateZoom(e: L.ZoomAnimEvent) {
    if (e.zoom === this._map.getZoom()) {
      tooltipProto._animateZoom.call(this, e);
    }
  }

  _setPosition(pos: L.Point) {
    const container = this.getElement();
    const direction = this.options.direction;
    const factors = LABEL_DIRECTIONS[direction];
    if (!factors) {
      if (this.labelDirection) {
        container.classList.remove('leaflet-tooltip-center');
        container.style.translate = '';
        this.labelDirection = null;
      }
      return tooltipProto._setPosition.call(this, pos);
    }
    if (this.labelDirection !== direction) {
      Object.keys(LABEL_DIRECTIONS).forEach(d => container.classList.toggle(`leaflet-tooltip-${d}`, d === direction));
      const [fx, fy] = factors;
      container.style.translate = `${-fx * 100}% ${-fy * 100}%`;
      container.style.translate = `round(${-fx * 100}%, 1px) round(${-fy * 100}%, 1px)`;
      this.labelDirection = direction;
    }
    setFlatPosition(container, pos.add(L.point(this.options.offset as L.PointTuple)).add(tooltipProto._getAnchor.call(this)));
  }
}

class FlatMarker extends L.Marker implements L.TB.FlatMarker {

  _setPos(pos: L.Point) {
    const icon: HTMLElement = (this as any)._icon;
    const shadow: HTMLElement = (this as any)._shadow;
    if (icon) {
      setFlatPosition(icon, pos);
    }
    if (shadow) {
      setFlatPosition(shadow, pos);
    }
    (this as any)._zIndex = pos.y + this.options.zIndexOffset;
    (this as any)._resetZIndex();
  }
}

const flatMarker = (latlng: L.LatLngExpression, options?: L.MarkerOptions): L.TB.FlatMarker => {
  return new FlatMarker(latlng, options);
}

const LABELS_BATCH_THRESHOLD = 200;

const LABELS_BATCH_INTERVAL = 500;

class LabelContentBatcher {

  private labels = new Set<LabelTooltip>();
  private changed = new Set<LabelTooltip>();
  private timer: ReturnType<typeof setTimeout> = null;

  public isBatching(): boolean {
    return this.labels.size > LABELS_BATCH_THRESHOLD;
  }

  public add(label: LabelTooltip) {
    this.labels.add(label);
  }

  public remove(label: LabelTooltip) {
    this.labels.delete(label);
    this.changed.delete(label);
    if (!this.changed.size) {
      clearTimeout(this.timer);
      this.timer = null;
    }
  }

  public contentChanged(label: LabelTooltip) {
    this.changed.add(label);
    this.timer ??= setTimeout(() => this.flush(), LABELS_BATCH_INTERVAL);
  }

  private flush() {
    this.timer = null;
    this.changed.forEach(label => label.update());
    this.changed.clear();
  }
}

const labelContentBatcher = (pane: HTMLElement): LabelContentBatcher => {
  const target = pane as HTMLElement & {_tbLabelContentBatcher?: LabelContentBatcher};
  target._tbLabelContentBatcher ??= new LabelContentBatcher();
  return target._tbLabelContentBatcher;
}

class LabelsPaneBackdrop {

  private readonly element: HTMLElement;
  private covered: L.Point = null;

  constructor(private map: L.Map, pane: HTMLElement) {
    this.element = L.DomUtil.create('div', 'tb-labels-pane-backdrop');
    pane.insertBefore(this.element, pane.firstChild);
    map.on('load moveend zoomend viewreset resize', this.update, this);
    map.on('move', this.onMove, this);
    map.once('unload', this.onUnload, this);
    this.update();
  }

  private onMove() {
    if (!this.covered) {
      return;
    }
    const size = this.map.getSize();
    const topLeft = this.map.containerPointToLayerPoint([0, 0]);
    if (Math.abs(topLeft.x - this.covered.x) > size.x / 2 || Math.abs(topLeft.y - this.covered.y) > size.y / 2) {
      this.update();
    }
  }

  private update() {
    const map = this.map as any;
    if (!map._loaded || !map._mapPane) {
      return;
    }
    const size = this.map.getSize();
    const topLeft = this.map.containerPointToLayerPoint([0, 0]);
    const style = this.element.style;
    style.left = `${topLeft.x - size.x}px`;
    style.top = `${topLeft.y - size.y}px`;
    style.width = `${size.x * 3}px`;
    style.height = `${size.y * 3}px`;
    this.covered = topLeft;
  }

  private onUnload() {
    this.map.off('load moveend zoomend viewreset resize', this.update, this);
    this.map.off('move', this.onMove, this);
  }
}

const labelsPaneBackdrop = (map: L.Map, pane: HTMLElement): void => {
  if (pane && !(pane as any)._tbLabelsPaneBackdrop) {
    (pane as any)._tbLabelsPaneBackdrop = new LabelsPaneBackdrop(map, pane);
  }
}

const labelTooltip = (content: L.Content, options?: L.TooltipOptions): L.TB.LabelTooltip => {
  return new LabelTooltip(options).setContent(content);
}

const sidebar = (options: TB.SidebarControlOptions): L.TB.SidebarControl => {
  return new SidebarControl(options);
}

const sidebarPane = <O extends TB.SidebarPaneControlOptions>(options: O): L.TB.SidebarPaneControl<O> => {
  return new SidebarPaneControl(options);
}

const layers = (options: TB.LayersControlOptions): L.TB.LayersControl => {
  return new LayersControl(options);
}

const groups = (options: TB.GroupsControlOptions): L.TB.GroupsControl => {
  return new GroupsControl(options);
}

const topToolbar = (options: TB.TopToolbarControlOptions): L.TB.TopToolbarControl => {
  return new TopToolbarControl(options);
}

const toolbar = (options: L.ControlOptions): L.TB.ToolbarControl => {
  return new ToolbarControl(options);
}

const bottomToolbar = (options: TB.BottomToolbarControlOptions): L.TB.BottomToolbarControl => {
  return new BottomToolbarControl(options);
}

class ChinaProvider extends L.TileLayer implements L.TB.TileLayer.ChinaProvider {

  static chinaProviders: L.TB.TileLayer.ChinaProvidersData = {
    Tencent: {
      Normal: "//rt{s}.map.gtimg.com/tile?z={z}&x={x}&y={-y}&type=vector&styleid=3",
      Satellite: "//p{s}.map.gtimg.com/sateTiles/{z}/{sx}/{sy}/{x}_{-y}.jpg",
      Terrain: "//p{s}.map.gtimg.com/demTiles/{z}/{sx}/{sy}/{x}_{-y}.jpg",
      Subdomains: '0123',
    }
  };

  constructor(type: string, options?: L.TileLayerOptions) {
    options = options || {};

    const parts = type.split('.');
    const providerName = parts[0];
    const mapName = parts[1];

    const url = ChinaProvider.chinaProviders[providerName][mapName];
    options.subdomains = ChinaProvider.chinaProviders[providerName].Subdomains;

    super(url, options);
  }

  getTileUrl(coords: L.Coords): string {
    const data = {
      s: this._getSubdomain(coords),
      x: coords.x,
      y: coords.y,
      z: this._getZoomForUrl(),
      sx: null,
      sy: null
    };
    if (this._map && !this._map.options.crs.infinite) {
      const invertedY = this._globalTileRange.max.y - coords.y;
      if (this.options.tms) {
        data['y'] = invertedY;
      }
      data['-y'] = invertedY;
    }
    data.sx = data.x >> 4;
    data.sy = (( 1 << data.z) - data.y) >> 4;
    return L.Util.template(this._url, L.Util.extend(data, this.options));
  }
}

const chinaProvider = (type: string, options?: L.TileLayerOptions): L.TB.TileLayer.ChinaProvider => {
  return new ChinaProvider(type, options);
}

// The worker is copied to assets by angular.json, bundlers cannot resolve it from import.meta.url
setWorkerUrl(new URL('assets/maplibre-gl/maplibre-gl-worker.mjs', document.baseURI).href);

// Same as MapLibre's own default maxZoom
const mapLibreGlDefaultMaxZoom = 22;
// Web Mercator latitude limit
const mapLibreGlMaxLatitude = 85.051129;
// MapLibre renders the world plus 3 copies on each side; longitude limit in degrees
const mapLibreGlMaxLongitude = 180 + 3 * 360;

class MapLibreGLLayer extends L.Layer implements TB.MapLibreGL.MapLibreGLLayer {

  options: TB.MapLibreGL.LeafletMapLibreGLMapOptions;

  private readonly _throttledUpdate: () => void;
  private _container: HTMLDivElement;
  private _glMap: MapLibreGLMap;
  private _actualCanvas: HTMLCanvasElement;
  private _offset: L.Point;
  private _zooming: boolean;
  private _glError = false;
  private _ownMaxBounds: L.LatLngBounds;
  private _prevMaxBoundsViscosity: number;

  constructor(options: TB.MapLibreGL.LeafletMapLibreGLMapOptions) {
    super();
    options = {
      maxZoom: mapLibreGlDefaultMaxZoom,
      ...options,
      updateInterval: 32,
      padding: 0.1,
      interactive: false,
      pane: 'tilePane'
    };
    options.attribution = this._loadAttribution(options);
    this._prepareTransformRequest(options);
    L.setOptions(this, options);
    this._throttledUpdate = L.Util.throttle(this._update, this.options.updateInterval, this);
  }

  beforeAdd(map: L.Map): this {
    if (!this.options.overlay) {
      map._addZoomLimit(this);
    }
    return this;
  }

  onAdd(map: L.Map): this {
    if (!this._container) {
      this._initContainer();
    }
    const paneName = this.getPaneName();
    map.getPane(paneName).appendChild(this._container);
    this._initGL();
    this._limitPan(map);

    this._offset = this._map.containerPointToLayerPoint([0, 0]);
    if ((this._map as any)._proxy && map.options.zoomAnimation) {
      L.DomEvent.on((map as any)._proxy, L.DomUtil.TRANSITION_END, this._transitionEnd, this);
    }
    this._update();
    return this;
  }

  onRemove(map: L.Map): this {
    if ((this._map as any)._proxy && this._map.options.zoomAnimation) {
      L.DomEvent.off((map as any)._proxy, L.DomUtil.TRANSITION_END, this._transitionEnd, this);
    }
    const paneName = this.getPaneName();
    map.getPane(paneName).removeChild(this._container);
    map._removeZoomLimit(this);
    this._releasePan(map);

    if (this._glMap) {
      this._glMap.remove();
    }
    this._glMap = null;

    return this;
  }

  getEvents(): { [p: string]: L.LeafletEventHandlerFn } {
    return {
      move: this._throttledUpdate, // sensibly throttle updating while panning
      zoomanim: this._animateZoom, // applys the zoom animation to the <canvas>
      zoom: this._pinchZoom, // animate every zoom event for smoother pinch-zooming
      zoomstart: this._zoomStart, // flag starting a zoom to disable panning
      zoomend: this._zoomEnd,
      resize: this._resize
    };
  }

  getMapLibreGLMap(): MapLibreGLMap {
    return this._glMap;
  }

  getCanvas(): HTMLCanvasElement {
    return this._glMap.getCanvas();
  }

  getSize(): L.Point {
    return this._map.getSize().multiplyBy(1 + this.options.padding * 2);
  }

  getBounds(): L.LatLngBounds {
    const halfSize = this.getSize().multiplyBy(0.5);
    const center = this._map.latLngToContainerPoint(this._map.getCenter());
    return L.latLngBounds(
      this._map.containerPointToLatLng(center.subtract(halfSize)),
      this._map.containerPointToLatLng(center.add(halfSize))
    );
  }

  getContainer(): HTMLDivElement {
    return this._container;
  }

  getPaneName(): string {
    return this._map.getPane(this.options.pane) ? this.options.pane : 'tilePane';
  }

  private _roundPoint(p: L.Point): L.Point {
    return new L.Point(Math.round(p.x), Math.round(p.y));
  }

  private _initContainer() {
    const container = this._container = L.DomUtil.create('div', 'leaflet-gl-layer');
    const size = this.getSize();
    const offset = this._map.getSize().multiplyBy(this.options.padding);
    container.style.width  = size.x + 'px';
    container.style.height = size.y + 'px';
    const topLeft = this._map.containerPointToLayerPoint([0, 0]).subtract(offset);
    L.DomUtil.setPosition(container, this._roundPoint(topLeft));
  }

  private _initGL() {
    const options = L.extend({}, this.options, {
      container: this._container,
      center: this._getGLCenter(),
      zoom: this._map.getZoom() - 1,
      attributionControl: false,
      transformConstrain: (lngLat: LngLat, zoom: number) => ({center: lngLat, zoom})
    });
    delete options.minZoom;
    delete options.maxZoom;
    delete options.overlay;
    this._glError = false;
    try {
      this._glMap = new MapLibreGLMap(options);
    } catch (e) {
      this._glError = true;
      this.fire(WEBGL_ERROR_EVENT, { error: e });
      return;
    }
    this._glMap.once('webglcontextlost', (e) => {
      this._glError = true;
      this.fire(WEBGL_ERROR_EVENT, {error: e});
    });
    this._glMap.once('load', () => {
      this.fire('load');
    });
    this._glMap.setMaxBounds(null);
    this._transformGL(this._glMap);
    this._actualCanvas = this._glMap._canvas;
    const canvas = this._actualCanvas;
    L.DomUtil.addClass(canvas, 'leaflet-image-layer');
    L.DomUtil.addClass(canvas, 'leaflet-zoom-animated');
    if (this.options.interactive) {
      L.DomUtil.addClass(canvas, 'leaflet-interactive');
    }
    if (this.options.className) {
      L.DomUtil.addClass(canvas, this.options.className);
    }
  }

  private _glReady(): boolean {
    return !this._glError && !!this._glMap;
  }

  private _update() {
    if (!this._map || !this._glReady()) {
      return;
    }
    this._offset = this._map.containerPointToLayerPoint([0, 0]);

    if (this._zooming) {
      return;
    }
    const size = this.getSize(),
      container = this._container,
      gl = this._glMap,
      offset = this._map.getSize().multiplyBy(this.options.padding),
      topLeft = this._map.containerPointToLayerPoint([0, 0]).subtract(offset);

    if (container.clientWidth !== size.x || container.clientHeight !== size.y) {
      container.style.width  = size.x + 'px';
      container.style.height = size.y + 'px';
      gl.resize();
    }

    this._transformGL(gl);

    L.DomUtil.setPosition(container, this._roundPoint(topLeft.add([0, this._getGLCenterOffsetY()])));
  }

  private _transformGL(gl: MapLibreGLMap) {
    gl.jumpTo({
      center: this._getGLCenter(),
      zoom: this._map.getZoom() - 1
    });
  }

  private _getGLCenter(): LngLat {
    const center = this._map.getCenter();
    const lat = Math.max(-mapLibreGlMaxLatitude, Math.min(mapLibreGlMaxLatitude, center.lat));
    return new LngLat(center.lng, lat);
  }

  private _getGLCenterOffsetY(): number {
    const glCenter = this._getGLCenter();
    const centerPoint = this._map.containerPointToLayerPoint(this._map.getSize().divideBy(2));
    const glCenterPoint = this._map.latLngToLayerPoint([glCenter.lat, glCenter.lng]);
    const offsetY = glCenterPoint.y - centerPoint.y;
    return Number.isFinite(offsetY) ? offsetY : 0;
  }

  private _limitPan(map: L.Map) {
    if (!this.options.overlay && !map.options.maxBounds) {
      this._ownMaxBounds = L.latLngBounds([-mapLibreGlMaxLatitude, -mapLibreGlMaxLongitude],
        [mapLibreGlMaxLatitude, mapLibreGlMaxLongitude]);
      this._prevMaxBoundsViscosity = map.options.maxBoundsViscosity;
      map.options.maxBoundsViscosity = 1;
      map.setMaxBounds(this._ownMaxBounds);
    }
  }

  private _releasePan(map: L.Map) {
    if (this._ownMaxBounds && map.options.maxBounds === this._ownMaxBounds) {
      map.setMaxBounds(null);
      map.options.maxBoundsViscosity = this._prevMaxBoundsViscosity;
      let handedOff = false;
      map.eachLayer((layer) => {
        if (!handedOff && layer !== this && layer instanceof MapLibreGLLayer && !layer.options.overlay) {
          layer._limitPan(map);
          handedOff = true;
        }
      });
    }
    this._ownMaxBounds = null;
  }

  private _pinchZoom() {
    if (!this._glReady()) { return; }
    this._glMap.jumpTo({
      zoom: this._map.getZoom() - 1,
      center: this._getGLCenter()
    });
  }

  private _animateZoom(e: L.ZoomAnimEvent) {
    if (!this._glReady() || !this._actualCanvas) { return; }
    const scale = this._map.getZoomScale(e.zoom);
    const padding = this._map.getSize().multiplyBy(this.options.padding * scale);
    const viewHalf = this.getSize().divideBy(2);

    const topLeft = this._map.project(e.center, e.zoom)
    .subtract(viewHalf)
    .add((this._map as any)._getMapPanePos()
    .add(padding)).round();

    const offset = this._map.project(this._map.getBounds().getNorthWest(), e.zoom)
                         .subtract(topLeft);

    L.DomUtil.setTransform(
      this._actualCanvas,
      offset.subtract(this._offset),
      scale
    );
  }

  private _zoomStart() {
    this._zooming = true;
  }

  private _zoomEnd() {
    if (!this._glReady() || !this._actualCanvas) { return; }
    const scale = this._map.getZoomScale(this._map.getZoom());
    L.DomUtil.setTransform(
      this._actualCanvas,
      null,
      scale
    );
    this._zooming = false;
    this._update();
  }

  private _transitionEnd() {
    if (!this._glReady()) { return; }
    L.Util.requestAnimFrame(() => {
      if (!this._glReady()) { return; }
      const zoom = this._map.getZoom();
      const center = this._getGLCenter();
      const offset = this._map.latLngToContainerPoint(
        this._map.getBounds().getNorthWest()
      );

      L.DomUtil.setTransform(this._actualCanvas, offset, 1);

      this._glMap.once('moveend', () => {
        this._zoomEnd();
      });
      this._glMap.jumpTo({
        center: center,
        zoom: zoom - 1
      });
    });
  }

  private _resize() {
    this._transitionEnd();
  }

  private _loadAttribution(options: TB.MapLibreGL.LeafletMapLibreGLMapOptions): string {
    if (options.attributionControl !== false && typeof options.attributionControl?.customAttribution === 'string') {
      return options.attributionControl.customAttribution;
    }
    if (options.attributionControl !== false) {
      const style = options.style;
      if (typeof style !== 'string' && style?.sources) {
        return Object.keys(style.sources)
        .map((sourceId) => {
          const source = style.sources[sourceId];
          return (source && source.type !== 'video' && source.type !== 'image'
            && typeof source.attribution === 'string') ? source.attribution.trim() : null;
        })
        .filter(Boolean) // Remove null/undefined values
        .join(', ');
      }
    }
    return '';
  }

  private _prepareTransformRequest(options: TB.MapLibreGL.LeafletMapLibreGLMapOptions) {
    if (!options.transformRequest) {
      const style = options.style;
      if (typeof style !== 'string' && style.glyphs) {
        const glyphs = style.glyphs;
        const glyphsRegexString = glyphs.replace(/[.*+?^$()|[\]\\/]/g, '\\$&').replace('{fontstack}', '(.*)').replace('{range}', '(.*)');
        const glyphsRegex = new RegExp(glyphsRegexString);
        options.transformRequest = (url, resourceType) => {
          if (resourceType === 'Glyphs' && glyphsRegex && glyphsRegex.test(url)) {
            const res = glyphsRegex.exec(url);
            if (res.length === 3) {
              const fontStack = res[1];
              const fonts = fontStack.split(',');
              if (fonts.length > 1) {
                const newFontStack = fonts[0];
                url = url.replace(fontStack, newFontStack);
              }
            }
          }
          return {url};
        };
      }
    }
  }
}

const mapLibreGLLayer = (options: TB.MapLibreGL.LeafletMapLibreGLMapOptions): TB.MapLibreGL.MapLibreGLLayer => {
  return new MapLibreGLLayer(options);
}

L.TB = L.TB || {
  SidebarControl,
  SidebarPaneControl,
  LayersControl,
  GroupsControl,
  TopToolbarButton,
  TopToolbarControl,
  ToolbarButton,
  ToolbarControl,
  BottomToolbarControl,
  Pattern,
  PatternElement,
  PatternShape,
  PatternRect,
  PatternPath,
  PatternImage,
  LabelTooltip,
  labelTooltip,
  FlatMarker,
  flatMarker,
  sidebar,
  sidebarPane,
  layers,
  groups,
  topToolbar,
  toolbar,
  bottomToolbar,
  TileLayer: {
    ChinaProvider
  },
  tileLayer: {
    chinaProvider
  },
  MapLibreGL: {
    MapLibreGLLayer,
    mapLibreGLLayer
  }
}
