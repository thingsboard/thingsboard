// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
function parseIpv4(address: string): bigint | null {
  const parts = address.split('.');
  if (parts.length !== 4 || !parts.every(part =>
    /^\d{1,3}$/.test(part) && Number(part) <= 255 && (part.length === 1 || part[0] !== '0'))) {
    return null;
  }
  return parts.reduce((acc, part) => (acc << 8n) | BigInt(part), 0n);
}

function parseIpv6(address: string): bigint | null {
  let hex = address;
  const ipv4Suffix = /^(.*:)(\d{1,3}(?:\.\d{1,3}){3})$/.exec(address);
  if (ipv4Suffix) {
    const v4 = parseIpv4(ipv4Suffix[2]);
    if (v4 === null) {
      return null;
    }
    hex = ipv4Suffix[1] + (v4 >> 16n).toString(16) + ':' + (v4 & 0xffffn).toString(16);
  }
  if ((hex.match(/::/g) || []).length > 1) {
    return null;
  }
  const [head, tail] = hex.includes('::') ? hex.split('::') : [hex, undefined];
  const headGroups = head ? head.split(':') : [];
  const tailGroups = tail ? tail.split(':') : [];
  const groups = [...headGroups, ...tailGroups];
  if (!groups.every(g => /^[0-9a-fA-F]{1,4}$/.test(g)) || (tail === undefined ? groups.length !== 8 : groups.length > 7)) {
    return null;
  }
  const full = tail === undefined ? groups : [...headGroups, ...Array(8 - groups.length).fill('0'), ...tailGroups];
  return full.reduce((acc, g) => (acc << 16n) | BigInt(parseInt(g, 16)), 0n);
}

interface ParsedIp {
  value: bigint;
  bits: number;
}

function parseIp(address: string): ParsedIp | null {
  const v4 = parseIpv4(address);
  if (v4 !== null) {
    return {value: v4, bits: 32};
  }
  const v6 = parseIpv6(address);
  if (v6 !== null && (v6 >> 32n) === 0xffffn) {
    return {value: v6 & 0xffffffffn, bits: 32};
  }
  return v6 !== null ? {value: v6, bits: 128} : null;
}

function parseIpOrCidr(value: string): {ip: ParsedIp; prefix: number} | null {
  const parts = value.split('/');
  if (parts.length > 2 || (parts.length === 2 && !/^\d{1,3}$/.test(parts[1]))) {
    return null;
  }
  const ip = parseIp(parts[0]);
  if (!ip) {
    return null;
  }
  const prefix = parts.length === 2 ? Number(parts[1]) : ip.bits;
  return prefix <= ip.bits ? {ip, prefix} : null;
}

// best-effort client-side check only - the backend is the authoritative validator
export function isValidIpOrCidr(value: string): boolean {
  return parseIpOrCidr(value) !== null;
}

export function isIpInAllowlist(ip: string, allowlist: string[]): boolean {
  const address = parseIp(ip);
  if (!address) {
    return false;
  }
  return allowlist.some(entry => {
    const cidr = parseIpOrCidr(entry);
    if (!cidr || cidr.ip.bits !== address.bits) {
      return false;
    }
    const shift = BigInt(address.bits - cidr.prefix);
    return (cidr.ip.value >> shift) === (address.value >> shift);
  });
}
