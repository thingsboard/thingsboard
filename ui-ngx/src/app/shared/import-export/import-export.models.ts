// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
import { Widget, WidgetTypeDetails } from '@app/shared/models/widget.models';
import { DashboardLayoutId } from '@shared/models/dashboard.models';
import { WidgetsBundle } from '@shared/models/widgets-bundle.model';
import { CustomerId } from '@shared/models/id/customer-id';
import { isDate, isObject } from '@core/utils';

export interface ImportWidgetResult {
  widget: Widget;
  layoutId: DashboardLayoutId;
}

export interface WidgetsBundleItem {
  widgetsBundle: WidgetsBundle;
  widgetTypes?: WidgetTypeDetails[];
  widgetTypeFqns?: string[];
}

export interface CsvToJsonConfig {
  delim?: string;
  header?: boolean;
}

export interface CsvToJsonResult {
  headers?: string[];
  rows?: any[][];
}

export type CSVDelimiter = ',' | ';' | '|' | '\t';

export enum ImportEntityColumnType {
  name = 'NAME',
  type = 'TYPE',
  label = 'LABEL',
  clientAttribute = 'CLIENT_ATTRIBUTE',
  sharedAttribute = 'SHARED_ATTRIBUTE',
  serverAttribute = 'SERVER_ATTRIBUTE',
  timeseries = 'TIMESERIES',
  accessToken = 'ACCESS_TOKEN',
  x509 = 'X509',
  mqttClientId = 'MQTT_CLIENT_ID',
  mqttUserName = 'MQTT_USER_NAME',
  mqttPassword = 'MQTT_PASSWORD',
  lwm2mClientEndpoint = 'LWM2M_CLIENT_ENDPOINT',
  lwm2mClientSecurityConfigMode = 'LWM2M_CLIENT_SECURITY_CONFIG_MODE',
  lwm2mClientIdentity = 'LWM2M_CLIENT_IDENTITY',
  lwm2mClientKey = 'LWM2M_CLIENT_KEY',
  lwm2mClientCert = 'LWM2M_CLIENT_CERT',
  lwm2mBootstrapServerSecurityMode = 'LWM2M_BOOTSTRAP_SERVER_SECURITY_MODE',
  lwm2mBootstrapServerClientPublicKeyOrId = 'LWM2M_BOOTSTRAP_SERVER_PUBLIC_KEY_OR_ID',
  lwm2mBootstrapServerClientSecretKey = 'LWM2M_BOOTSTRAP_SERVER_SECRET_KEY',
  lwm2mServerSecurityMode = 'LWM2M_SERVER_SECURITY_MODE',
  lwm2mServerClientPublicKeyOrId = 'LWM2M_SERVER_CLIENT_PUBLIC_KEY_OR_ID',
  lwm2mServerClientSecretKey = 'LWM2M_SERVER_CLIENT_SECRET_KEY',
  snmpHost = 'SNMP_HOST',
  snmpPort = 'SNMP_PORT',
  snmpVersion = 'SNMP_VERSION',
  snmpCommunityString = 'SNMP_COMMUNITY_STRING',
  isGateway = 'IS_GATEWAY',
  overwriteActivityTime = 'OVERWRITE_ACTIVITY_TIME',
  description = 'DESCRIPTION',
  edgeLicenseKey = 'EDGE_LICENSE_KEY',
  cloudEndpoint = 'CLOUD_ENDPOINT',
  routingKey = 'ROUTING_KEY',
  secret = 'SECRET'
}

export const importEntityColumnTypeTranslations = new Map<ImportEntityColumnType, string>(
  [
    [ImportEntityColumnType.name, 'import.column-type.name'],
    [ImportEntityColumnType.type, 'import.column-type.type'],
    [ImportEntityColumnType.label, 'import.column-type.label'],
    [ImportEntityColumnType.clientAttribute, 'import.column-type.client-attribute'],
    [ImportEntityColumnType.sharedAttribute, 'import.column-type.shared-attribute'],
    [ImportEntityColumnType.serverAttribute, 'import.column-type.server-attribute'],
    [ImportEntityColumnType.timeseries, 'import.column-type.timeseries'],
    [ImportEntityColumnType.accessToken, 'import.column-type.access-token'],
    [ImportEntityColumnType.x509, 'import.column-type.x509'],
    [ImportEntityColumnType.mqttClientId, 'import.column-type.mqtt.client-id'],
    [ImportEntityColumnType.mqttUserName, 'import.column-type.mqtt.user-name'],
    [ImportEntityColumnType.mqttPassword, 'import.column-type.mqtt.password'],
    [ImportEntityColumnType.lwm2mClientEndpoint, 'import.column-type.lwm2m.client-endpoint'],
    [ImportEntityColumnType.lwm2mClientSecurityConfigMode, 'import.column-type.lwm2m.security-config-mode'],
    [ImportEntityColumnType.lwm2mClientIdentity, 'import.column-type.lwm2m.client-identity'],
    [ImportEntityColumnType.lwm2mClientKey, 'import.column-type.lwm2m.client-key'],
    [ImportEntityColumnType.lwm2mClientCert, 'import.column-type.lwm2m.client-cert'],
    [ImportEntityColumnType.lwm2mBootstrapServerSecurityMode, 'import.column-type.lwm2m.bootstrap-server-security-mode'],
    [ImportEntityColumnType.lwm2mBootstrapServerClientPublicKeyOrId, 'import.column-type.lwm2m.bootstrap-server-public-key-id'],
    [ImportEntityColumnType.lwm2mBootstrapServerClientSecretKey, 'import.column-type.lwm2m.bootstrap-server-secret-key'],
    [ImportEntityColumnType.lwm2mServerSecurityMode, 'import.column-type.lwm2m.lwm2m-server-security-mode'],
    [ImportEntityColumnType.lwm2mServerClientPublicKeyOrId, 'import.column-type.lwm2m.lwm2m-server-public-key-id'],
    [ImportEntityColumnType.lwm2mServerClientSecretKey, 'import.column-type.lwm2m.lwm2m-server-secret-key'],
    [ImportEntityColumnType.snmpHost, 'import.column-type.snmp.host'],
    [ImportEntityColumnType.snmpPort, 'import.column-type.snmp.port'],
    [ImportEntityColumnType.snmpVersion, 'import.column-type.snmp.version'],
    [ImportEntityColumnType.snmpCommunityString, 'import.column-type.snmp.community-string'],
    [ImportEntityColumnType.isGateway, 'import.column-type.isgateway'],
    [ImportEntityColumnType.overwriteActivityTime, 'device.overwrite-activity-time'],
    [ImportEntityColumnType.description, 'import.column-type.description'],
    [ImportEntityColumnType.edgeLicenseKey, 'import.column-type.edge-license-key'],
    [ImportEntityColumnType.cloudEndpoint, 'import.column-type.cloud-endpoint'],
    [ImportEntityColumnType.routingKey, 'import.column-type.routing-key'],
    [ImportEntityColumnType.secret, 'import.column-type.secret']
  ]
);

export interface CsvColumnParam {
  type: ImportEntityColumnType;
  key: string;
  sampleData: any;
}

export interface ColumnMapping {
  type: ImportEntityColumnType;
  key?: string;
}

export interface BulkImportRequest {
  file: string;
  customerId?: CustomerId;
  entityGroupId: string;
  mapping: {
    columns: Array<ColumnMapping>;
    delimiter: CSVDelimiter;
    header: boolean;
    update: boolean;
  };
}

export interface BulkImportResult {
  created: number;
  updated: number;
  errors: number;
  errorsList: Array<string>;
}

export interface FileType {
  mimeType: string;
  extension: string;
}

export const TEXT_TYPE: FileType = {
  mimeType: 'text/plain',
  extension: 'txt'
};

export const JSON_TYPE: FileType = {
  mimeType: 'text/json',
  extension: 'json'
};

export const CSV_TYPE: FileType = {
  mimeType: 'text/csv',
  extension: 'csv'
};

export const XLS_TYPE: FileType = {
  mimeType: 'application/vnd.ms-excel',
  extension: 'xls'
};

export const XLSX_TYPE: FileType = {
  mimeType: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
  extension: 'xlsx'
};

export const ZIP_TYPE: FileType = {
  mimeType: 'application/zip',
  extension: 'zip'
};


const UNIT_PART = String.raw`[^=+\-@*^&|!()'"<>,;:{}[\]]|(?:\^-?|[-*])(?=[\p{L}\p{N}])`;
const UNIT = String.raw`(?![\s\d./%*^\-])(?:/\((?:${UNIT_PART})+\)|${UNIT_PART})+`;
const SIGNED_NUMBER_WITH_UNIT =
  new RegExp(String.raw`^[+-](?=([.,]?\d+(?:[.,\p{Zs}]\d+)*\.?(?:[eE][+-]?\d+)?))\1\s*(?:%\s*\p{L}*|${UNIT})?[)\]}"]*$`, 'u');
const CELL_PART = /[^,;\t\r\n]+/g;
const CALL_OR_OPERATOR = /[(|!*^&]/;

export function isFormulaLikeText(value: string): boolean {
  const text = value.trim();
  if (text.startsWith('=')) {
    return text !== '=';
  }
  return /^[+\-@]/.test(text) && /[\p{L}\p{N}]/u.test(text) && !SIGNED_NUMBER_WITH_UNIT.test(text);
}

function isFormulaLikeInnerPart(part: string): boolean {
  return part.trim().startsWith('=') || (CALL_OR_OPERATOR.test(part) && isFormulaLikeText(part));
}

export function escapeFormulaLikeText(value: string): string {
  const text = value.replace(CELL_PART, (part, offset) =>
    (offset > 0 ? isFormulaLikeInnerPart(part) : isFormulaLikeText(part)) ? `'${part}` : part);
  return isFormulaLikeText(text) ? `'${text}` : text;
}

export function stringifyIfObject(value: any): any {
  return isObject(value) && !isDate(value) ? JSON.stringify(value) : value;
}

export const XLS_TEXT_CELL_ATTRIBUTES = ` style='mso-number-format:"\\@"' sdnum="1033;0;@"`;

export const TEMPLATE_XLS = `
  <html xmlns:o="urn:schemas-microsoft-com:office:office" xmlns:x="urn:schemas-microsoft-com:office:excel" xmlns="http://www.w3.org/TR/REC-html40">
  <meta http-equiv="content-type" content="application/vnd.ms-excel; charset=UTF-8"/>
  <head><!--[if gte mso 9]><xml>
  <x:ExcelWorkbook><x:ExcelWorksheets><x:ExcelWorksheet><x:Name>{title}</x:Name><x:WorksheetOptions><x:DisplayGridlines/></x:WorksheetOptions></x:ExcelWorksheet></x:ExcelWorksheets></x:ExcelWorkbook></xml>
  <![endif]--></head>
  <body>{table}</body></html>`;

interface CsvRow {
  line: number;
  values: string[];
  malformed: boolean;
}

export function convertCSVToJson(csvdata: string, config: CsvToJsonConfig,
                                 onError: (messageId: string, params?: any) => void): CsvToJsonResult | number {
  config = config || {};
  const delim = config.delim || ',';
  const header = config.header || false;
  const result: CsvToJsonResult = {};
  const csvrows = parseCsvRows(csvdata, delim);
  const firstRow = csvrows[0];
  if (!firstRow || (!firstRow.malformed && firstRow.values.length < 2)) {
    onError('import.import-csv-number-columns-error');
    return -1;
  }
  result.headers = firstRow.values;
  result.rows = [];
  for (const row of csvrows) {
    if (row.malformed || row.values.length !== result.headers.length) {
      onError('import.import-csv-invalid-format-error', {line: row.line});
      return -1;
    }
    if (!header || row !== firstRow) {
      result.rows.push(row.values.map(value => convertStringToJSType(value)));
    }
  }
  if (!result.rows.length) {
    onError('import.import-csv-no-data-error');
    return -1;
  }
  return result;
}

function parseCsvRows(text: string, delim: string): CsvRow[] {
  const rows: CsvRow[] = [];
  let line = 1;
  let pos = 0;
  while (pos < text.length) {
    const rowStart = pos;
    const row: CsvRow = {line, values: [], malformed: false};
    let valueEnd: number;
    do {
      if (text[pos] === '"') {
        const closingQuote = findClosingQuote(text, pos + 1);
        valueEnd = closingQuote === -1 ? text.length : findValueEnd(text, closingQuote + 1, delim);
        if (closingQuote === -1 || !isJavaWhitespace(text.slice(closingQuote + 1, valueEnd))) {
          row.malformed = true;
          rows.push(row);
          return rows;
        }
        row.values.push(text.slice(pos + 1, closingQuote).replace(/""/g, '"'));
      } else {
        valueEnd = findValueEnd(text, pos, delim);
        row.values.push(text.slice(pos, valueEnd));
      }
      pos = valueEnd + 1;
    } while (text[valueEnd] === delim);
    if (valueEnd > rowStart) {
      rows.push(row);
    }
    pos = valueEnd + (text.startsWith('\r\n', valueEnd) ? 2 : 1);
    line += text.slice(rowStart, pos).split(/\r\n|\r|\n/).length - 1;
  }
  return rows;
}

function findClosingQuote(text: string, from: number): number {
  let pos = text.indexOf('"', from);
  while (pos !== -1 && text[pos + 1] === '"') {
    pos = text.indexOf('"', pos + 2);
  }
  return pos;
}

function findValueEnd(text: string, from: number, delim: string): number {
  let pos = from;
  while (pos < text.length && text[pos] !== delim && text[pos] !== '\r' && text[pos] !== '\n') {
    pos++;
  }
  return pos;
}

function isJavaWhitespace(text: string): boolean {
  return Array.from(text).every(char => (char >= '\x1c' && char <= '\x1f') || /[^\S\u00a0\u2007\u202f\ufeff]/.test(char));
}

function isNumeric(str: any): boolean {
  str = str.replace(',', '.');
  return (str - parseFloat(str) + 1) >= 0 && Number(str).toString() === str;
}

function convertStringToJSType(str: string): any {
  if (isNumeric(str.replace(',', '.'))) {
    return parseFloat(str.replace(',', '.'));
  }
  if (str.search(/^(true|false)$/i) === 0) {
    return str.toLowerCase() === 'true';
  }
  if (str === '') {
    return null;
  }
  return str;
}
