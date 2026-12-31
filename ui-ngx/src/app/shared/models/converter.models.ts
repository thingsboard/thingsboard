// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { BaseData, ExportableEntity } from '@shared/models/base-data';
import { TenantId } from '@shared/models/id/tenant-id';
import { ConverterId } from '@shared/models/id/converter-id';
import { ContentType } from '@shared/models/constants';
import { ActivatedRouteSnapshot } from '@angular/router';
import { IntegrationType } from '@shared/models/integration.models';
import { ScriptLanguage } from '@shared/models/rule-node.models';
import { HasEntityDebugSettings } from '@shared/models/entity.models';
import { EntityType } from '@shared/models/entity-type.models';

export enum ConverterType {
  UPLINK = 'UPLINK',
  DOWNLINK = 'DOWNLINK'
}

export const IntegrationTbelDefaultDecodersUrl = new Map<IntegrationType, string>([
  [IntegrationType.COAP, '/assets/converters/COAP/uplink/tbel.raw'],
  [IntegrationType.CHIRPSTACK, '/assets/converters/CHIRPSTACK/uplink/tbel.raw'],
  [IntegrationType.LORIOT, '/assets/converters/LORIOT/uplink/tbel.raw'],
  [IntegrationType.TTI,'/assets/converters/TTI/uplink/tbel.raw'],
  [IntegrationType.TTN, '/assets/converters/TTN/uplink/tbel.raw'],
  [IntegrationType.SIGFOX, '/assets/converters/SIGFOX/uplink/tbel.raw'],
  [IntegrationType.AZURE_IOT_HUB, '/assets/converters/AZURE_IOT_HUB/uplink/tbel.raw'],
  [IntegrationType.AZURE_EVENT_HUB, '/assets/converters/AZURE_EVENT_HUB/uplink/tbel.raw'],
  [IntegrationType.AZURE_SERVICE_BUS, '/assets/converters/AZURE_SERVICE_BUS/uplink/tbel.raw'],
  [IntegrationType.AWS_IOT, '/assets/converters/AWS_IOT/uplink/tbel.raw'],
  [IntegrationType.KPN, '/assets/converters/KPN/uplink/tbel.raw'],
  [IntegrationType.THINGPARK, '/assets/converters/THINGPARK/uplink/tbel.raw'],
  [IntegrationType.TPE, '/assets/converters/TPE/uplink/tbel.raw'],
  [IntegrationType.PARTICLE, '/assets/converters/PARTICLE/uplink/tbel.raw'],
  [IntegrationType.MQTT, '/assets/converters/MQTT/uplink/tbel.raw']
]);

export const IntegrationJSDefaultDecodersUrl = new Map<IntegrationType, string>([
  [IntegrationType.COAP, '/assets/converters/COAP/uplink/js.raw'],
  [IntegrationType.CHIRPSTACK, '/assets/converters/CHIRPSTACK/uplink/js.raw'],
  [IntegrationType.LORIOT, '/assets/converters/LORIOT/uplink/js.raw'],
  [IntegrationType.TTI,'/assets/converters/TTI/uplink/js.raw'],
  [IntegrationType.TTN, '/assets/converters/TTN/uplink/js.raw'],
  [IntegrationType.THINGPARK, '/assets/converters/THINGPARK/uplink/js.raw'],
  [IntegrationType.AZURE_IOT_HUB, '/assets/converters/AZURE_IOT_HUB/uplink/js.raw'],
  [IntegrationType.TPE, '/assets/converters/TPE/uplink/js.raw'],
  [IntegrationType.PARTICLE, '/assets/converters/PARTICLE/uplink/js.raw'],
  [IntegrationType.MQTT, '/assets/converters/MQTT/uplink/js.raw']
]);

export const IntegrationTbelDefaultEncodersUrl = new Map<IntegrationType, string>([
  [IntegrationType.OPC_UA, '/assets/converters/OPC_UA/downlink/tbel.raw'],
  [IntegrationType.TTI, '/assets/converters/TTI/downlink/tbel.raw'],
  [IntegrationType.TTN, '/assets/converters/TTN/downlink/tbel.raw'],
  [IntegrationType.MQTT, '/assets/converters/MQTT/downlink/tbel.raw'],
  [IntegrationType.CHIRPSTACK, '/assets/converters/CHIRPSTACK/downlink/tbel.raw'],
  [IntegrationType.LORIOT, '/assets/converters/LORIOT/downlink/tbel.raw'],
  [IntegrationType.PARTICLE, '/assets/converters/PARTICLE/downlink/tbel.raw']
])

export const IntegrationJSDefaultEncodersUrl = new Map<IntegrationType, string>([
  [IntegrationType.TTI, '/assets/converters/TTI/downlink/js.raw'],
  [IntegrationType.TTN, '/assets/converters/TTN/downlink/js.raw'],
  [IntegrationType.MQTT, '/assets/converters/MQTT/downlink/js.raw'],
  [IntegrationType.CHIRPSTACK, '/assets/converters/CHIRPSTACK/downlink/js.raw'],
  [IntegrationType.LORIOT, '/assets/converters/LORIOT/downlink/js.raw'],
  [IntegrationType.PARTICLE, '/assets/converters/PARTICLE/downlink/js.raw']
])

export const jsDefaultConvertersUrl = new Map<ConverterType, string>([
  [ConverterType.UPLINK, '/assets/converters/default/uplink/js.raw' ],
  [ConverterType.DOWNLINK, '/assets/converters/default/downlink/js.raw'],
]);

export const jsDefaultConvertersV2Url = new Map<ConverterType, string>([
  [ConverterType.UPLINK, '/assets/converters/default/uplink/js-v2.raw'],
  [ConverterType.DOWNLINK, '/assets/converters/default/downlink/js.raw'],
]);

export const tbelDefaultConvertersUrl = new Map<ConverterType, string>([
  [ConverterType.UPLINK, '/assets/converters/default/uplink/tbel.raw' ],
  [ConverterType.DOWNLINK, '/assets/converters/default/downlink/tbel.raw'],
]);

export const tbelDefaultConvertersV2Url = new Map<ConverterType, string>([
  [ConverterType.UPLINK, '/assets/converters/default/uplink/tbel.raw' ],
  [ConverterType.DOWNLINK, '/assets/converters/default/downlink/tbel.raw'],
]);

export const DefaultUpdateOnlyKeysValue = ['manufacturer'];
export type DefaultUpdateOnlyKeys = {[key in IntegrationType]?: Array<string>};

export const converterTypeTranslationMap = new Map<ConverterType, string>(
  [
    [ConverterType.UPLINK, 'converter.type-uplink'],
    [ConverterType.DOWNLINK, 'converter.type-downlink'],
  ]
);

export const converterTypeTitleTranslationMap = new Map<ConverterType, string>(
  [
    [ConverterType.UPLINK, 'integration.uplink-converter'],
    [ConverterType.DOWNLINK, 'integration.downlink-converter'],
  ]
);

export type ConverterVersion = 1 | 2;

export interface Converter extends BaseData<ConverterId>, ExportableEntity<ConverterId>, HasEntityDebugSettings {
  tenantId?: TenantId;
  name: string;
  type: ConverterType;
  configuration: ConverterConfig & Partial<ConverterConfigV2>;
  additionalInfo?: any;
  edgeTemplate: boolean;
  integrationType?: IntegrationType;
  converterVersion: ConverterVersion;
}

export interface ConverterConfig {
  scriptLang: ScriptLanguage;
  decoder: string;
  tbelDecoder: string;
  encoder: string;
  tbelEncoder: string;
  updateOnlyKeys: string[];
}

export interface ConverterConfigV2 extends ConverterConfig {
  type: EntityType.DEVICE | EntityType.ASSET;
  name: string;
  profile: string;
  label: string;
  customer: string;
  group: string;
  attributes: string[];
  telemetry: string[];
}

export interface ConverterMsg {
  payload: any;
  metadata: {[key: string]: string};
}

export interface ConvertedInputMsgParams {
  metadata: {[key: string]: string};
  payload: {[key: string]: string};
}

export interface ConvertedInputMsgResult {
  payload: any;
  metadata: Record<string, unknown>;
  contentType: ContentType;
  stringContent?: string;
}

export interface TestUpLinkInputParams {
  metadata: {[key: string]: string};
  payload: string;
  decoder: string;
  converter: Converter;
}

export interface TestDownLinkInputParams {
  metadata: {[key: string]: string};
  msg: string;
  msgType: string;
  integrationMetadata: {[key: string]: string};
  encoder: string;
}

export interface LatestConverterParameters {
  converterVersion?: ConverterVersion;
  converterType?: ConverterType;
  integrationType?: IntegrationType;
  integrationName?: string;
}

export type TestConverterInputParams = TestUpLinkInputParams & TestDownLinkInputParams;

export interface TestConverterResult {
  output: string;
  outputMsg?: Record<string, any>;
  error: string;
}

export interface ConverterDebugInput {
  inContentType: ContentType;
  inContent: string;
  inMetadata: string;
  inMsgType: string;
  inIntegrationMetadata: string;
}

export enum ConverterSourceType {
  NEW = 'new',
  EXISTING = 'existing',
  LIBRARY = 'library',
  SKIP = 'skip',
}

export interface ConverterLibraryInfo {
  vendor: string;
  model: string;
}

export interface Vendor {
  name: string;
  logo: string;
}

export interface Model {
  name: string;
  photo: string;
  info: {
    description: string;
    label: string;
    url: string;
  };
  searchText?: string;
}

export function getConverterHelpLink(converter: Converter) {
  let link = 'converters';
  if (converter && converter.type) {
    if (converter.type === ConverterType.UPLINK) {
      link = 'uplinkConverters';
    } else {
      link = 'downlinkConverters';
    }
  }
  return link;
}

export interface ConverterParams {
  converterScope: string;
}

export function resolveConverterParams(route: ActivatedRouteSnapshot): ConverterParams {
  return {
    converterScope: route.data.convertersType ? route.data.convertersType : 'tenant'
  };
}

const getJsTemplateUrl = (
  converterType: ConverterType,
  converterVersion: ConverterVersion
): string => {
  const url =
    converterVersion === 2
      ? jsDefaultConvertersV2Url.get(converterType)
      : jsDefaultConvertersUrl.get(converterType);
  if (!url) {
    throw new Error(
      `JS template URL not found for converterType: ${converterType} and converterVersion: ${converterVersion}`
    );
  }
  return url;
};

const getTbelTemplateUrl = (
  converterType: ConverterType,
  converterVersion: ConverterVersion
): string => {
  const url =
    converterVersion === 2
      ? tbelDefaultConvertersV2Url.get(converterType)
      : tbelDefaultConvertersUrl.get(converterType);
  if (!url) {
    throw new Error(
      `Tbel template URL not found for converterType: ${converterType} and converterVersion: ${converterVersion}`
    );
  }
  return url;
};

export const getTargetField =
  (converterType: ConverterType, scriptLang: ScriptLanguage): string => {
    return scriptLang === ScriptLanguage.TBEL
      ? (converterType === ConverterType.UPLINK ? 'tbelDecoder' : 'tbelEncoder')
      : (converterType === ConverterType.UPLINK ? 'decoder' : 'encoder');
  }

export const getTargetTemplateUrl =
  (converterType: ConverterType, scriptLang: ScriptLanguage,
   integrationType: IntegrationType, converterVersion: ConverterVersion = 1): string => {
    const isJs = scriptLang === ScriptLanguage.JS;
    const isUplink = converterType === ConverterType.UPLINK;
    // Integration-specific template map for this (language, direction); UPLINK -> decoders, DOWNLINK -> encoders.
    const integrationUrls = isJs
      ? (isUplink ? IntegrationJSDefaultDecodersUrl : IntegrationJSDefaultEncodersUrl)
      : (isUplink ? IntegrationTbelDefaultDecodersUrl : IntegrationTbelDefaultEncodersUrl);
    if (integrationUrls.has(integrationType)) {
      return integrationUrls.get(integrationType);
    }
    // Fall back to the generic template for the script language.
    return isJs
      ? getJsTemplateUrl(converterType, converterVersion)
      : getTbelTemplateUrl(converterType, converterVersion);
  }

const getTbelConverterFunctionHeldId = (converterType: ConverterType, converterVersion: ConverterVersion): string => {
  return converterVersion === 2
    ? (converterType === ConverterType.UPLINK ? 'converter/tbel/decoder_fn_v2' : 'converter/tbel/encoder_fn')
    : (converterType === ConverterType.UPLINK ? 'converter/tbel/decoder_fn' : 'converter/tbel/encoder_fn')
}

const getJsConverterFunctionHeldId = (converterType: ConverterType, converterVersion: ConverterVersion): string => {
  return converterVersion === 2
    ? (converterType === ConverterType.UPLINK ? 'converter/decoder_fn_v2' : 'converter/encoder_fn')
    : (converterType === ConverterType.UPLINK ? 'converter/decoder_fn' : 'converter/encoder_fn')
}

export const getConverterFunctionHeldId =
  (converterType: ConverterType, scriptLang: ScriptLanguage, converterVersion: ConverterVersion): string => {
    return scriptLang === ScriptLanguage.TBEL
      ? getTbelConverterFunctionHeldId(converterType, converterVersion)
      : getJsConverterFunctionHeldId(converterType, converterVersion);
  }

export const getConverterFunctionHeldPopupStyle =
  (converterType: ConverterType): Record<string, string> => {
    return converterType === ConverterType.DOWNLINK ? {width: '700px'} : {width: '1300px'};
  }

export const getConverterFunctionName =
  (converterType: ConverterType, converterVersion: ConverterVersion): string => {
  return converterType === ConverterType.UPLINK
    ? converterVersion === 2 ? 'payloadDecoder' : 'decoder'
    : 'encoder';
}

export const getConverterTestFunctionName =
  (converterType: ConverterType, converterVersion: ConverterVersion): string => {
    return converterType === ConverterType.UPLINK
      ? converterVersion === 2 ? 'converter.test-payload-decoder' : 'converter.test-decoder-fuction'
      : 'converter.test-encoder-fuction';
  }

const decoderArgs = ['payload', 'metadata'];
const encoderArgs = ['msg', 'metadata', 'msgType', 'integrationMetadata'];

export const getConverterFunctionArgs =
  (converterType: ConverterType): string[] => converterType === ConverterType.UPLINK ? decoderArgs : encoderArgs;
