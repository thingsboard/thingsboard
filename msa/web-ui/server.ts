// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
import express from 'express';
import config from 'config';
import { _logger}  from './config/logger';
import path from 'path';
import http, { ServerResponse } from 'http';
import httpProxy from 'http-proxy';
import fs from 'fs';
import crypto from 'crypto';
import historyApiFallback from 'connect-history-api-fallback';
import { Socket } from 'net';
import Negotiator from 'negotiator';
import { ErrorRequestHandler, RequestHandler } from 'express';

const logger = _logger('main');

let server: http.Server | null;
let connections: Socket[] = [];

// in server preference order; must match the encoders in ui-ngx/compress-build.js
const precompressedEncodings = [
    {encoding: 'br', ext: '.br'},
    {encoding: 'gzip', ext: '.gz'}
];

// Angular outputHashing "all": content-hashed bundles are written to the top level of public only
const hashedFileName = /-[A-Z0-9]{8}\.[a-z0-9]+$/;

interface PrecompressedVariant {
    encoding: string;
    ext: string;
    files: Set<string>;
}

(async() => {
    try {
        logger.info('Starting ThingsBoard Web UI Microservice...');

        const bindAddress: string = config.get('server.address');
        const bindPort = Number(config.get('server.port'));

        const thingsboardEnableProxy: string = config.get('thingsboard.enableProxy');

        const thingsboardHost: string = config.get('thingsboard.host');
        const thingsboardPort = Number(config.get('thingsboard.port'));

        logger.info('Bind address: %s', bindAddress);
        logger.info('Bind port: %s', bindPort);
        logger.info('ThingsBoard Enable Proxy: %s', thingsboardEnableProxy);
        logger.info('ThingsBoard host: %s', thingsboardHost);
        logger.info('ThingsBoard port: %s', thingsboardPort);

        const useApiProxy = thingsboardEnableProxy === "true";

        let webDir = path.join(__dirname, 'web');

        if (typeof process.env.WEB_FOLDER !== 'undefined') {
            webDir = path.resolve(process.env.WEB_FOLDER);
        }
        logger.info('Web folder: %s', webDir);

        const app = express();
        server = http.createServer(app);

        // Build security headers map once at startup.
        // node-config passes env var overrides as strings, so enabled can be boolean or string.
        const isEnabled = (val: any) => val === true || val === 'true';
        const securityHeaders: Record<string, string> = {};
        const hc: any = config.get('security.headers');
        if (isEnabled(hc['x-content-type-options']?.enabled)) {
            securityHeaders['X-Content-Type-Options'] = 'nosniff';
        }
        if (isEnabled(hc['referrer-policy']?.enabled)) {
            securityHeaders['Referrer-Policy'] = hc['referrer-policy']?.value || 'strict-origin-when-cross-origin';
        }
        if (isEnabled(hc['x-frame-options']?.enabled)) {
            securityHeaders['X-Frame-Options'] = hc['x-frame-options']?.value || 'SAMEORIGIN';
        }
        if (isEnabled(hc['content-security-policy']?.enabled) && hc['content-security-policy']?.value) {
            const csp = hc['content-security-policy'];
            const name = isEnabled(csp['report-only'])
                ? 'Content-Security-Policy-Report-Only' : 'Content-Security-Policy';
            securityHeaders[name] = csp.value;
        }
        logger.info('Security headers: %s', JSON.stringify(securityHeaders));

        const compressionEnabled = isEnabled(config.get('server.compression.enabled'));
        logger.info('HTTP response compression enabled: %s', compressionEnabled);

        // Apply security headers to all responses
        app.use((_req, res, next) => {
            for (const [name, value] of Object.entries(securityHeaders)) {
                res.setHeader(name, value);
            }
            next();
        });

        let apiProxy: httpProxy;
        if (useApiProxy) {
            apiProxy = httpProxy.createProxyServer({
                target: {
                    host: thingsboardHost,
                    port: thingsboardPort
                }
            });

            apiProxy.on('error', (err, req, res) => {
                logger.warn('API proxy error: %s', err.message);
                if (res instanceof ServerResponse) {
                    res.writeHead(500);
                    const error = err as any;
                    if (error.code && error.code === 'ECONNREFUSED') {
                        res.end('Unable to connect to ThingsBoard server.');
                    } else {
                        res.end('ThingsBoard server connection error: ' + error.code ? error.code : '');
                    }
                }
            });
            app.all('/api/*splat', (req, res) => {
              logger.debug(req.method + ' ' + req.originalUrl);
              apiProxy.web(req, res);
            });

            app.all('/static/rulenode/*splat', (req, res) => {
              apiProxy.web(req, res);
            });

            server.on('upgrade', (req, socket, head) => {
              apiProxy.ws(req, socket, head);
            });
        }

        // UI files carry no Last-Modified, so If-Unmodified-Since must be ignored (RFC 9110 13.1.4); send would answer 412
        app.use((req, _res, next) => {
            delete req.headers['if-unmodified-since'];
            next();
        });

        app.use(historyApiFallback());

        const root = path.join(webDir, 'public');
        const files = listFiles(root);
        const contentHashes = hashUnversionedFiles(root, files);

        // Hashed bundles change name with content. Other files keep their name across releases
        // and share Maven's fixed mtime, so caches must revalidate them against a content ETag.
        const setCacheHeaders = (res: ServerResponse, file: string, encoding?: string) => {
            if (isHashedFile(root, file)) {
                res.setHeader('Cache-Control', 'public, max-age=31536000, immutable');
            } else {
                res.setHeader('Cache-Control', 'no-cache');
                const hash = contentHashes.get(file);
                if (hash) {
                    res.setHeader('ETag', `W/"${hash}${encoding ? '-' + encoding : ''}"`);
                }
            }
        };

        // No per-request compression: zlib/brotli fragment native memory that glibc never returns, until OOM
        if (compressionEnabled) {
            const variants = listPrecompressedFiles(root, files);
            if (variants.some(({files}) => files.size)) {
                logger.info('Pre-compressed files: %s', variants.map(({encoding, files}) => `${encoding} ${files.size}`).join(', '));
            } else {
                logger.warn('No pre-compressed (.br/.gz) UI files in %s: UI files are served uncompressed', root);
            }
            app.use(precompressedStatic(root, variants, setCacheHeaders));
        }

        const staticServe = express.static(root, {lastModified: false, setHeaders: (res, file) => setCacheHeaders(res, file)});

        const indexHtmlFallback: RequestHandler = (req, res, next) => {
          const indexHtml = path.join(root, 'index.html');
          setCacheHeaders(res, indexHtml);
          res.sendFile(indexHtml, {lastModified: false});
        };

        app.use(staticServe);

        const indexHtmlFallbackPaths = [
          /^\/resources\/scada-symbols\/(?:system|tenant)\/[^/]+$/
        ];

        app.use(indexHtmlFallbackPaths, indexHtmlFallback);

        // send sets the cache headers before it checks preconditions and ranges: a 412 or 416 must not keep them
        const dropCacheHeadersOnError: ErrorRequestHandler = (err, _req, res, next) => {
            if (!res.headersSent) {
                res.removeHeader('Cache-Control');
                res.removeHeader('ETag');
            }
            next(err);
        };
        app.use(dropCacheHeadersOnError);

        server.listen(bindPort, bindAddress, () => {
            logger.info('==> 🌎  Listening on port %s.', bindPort);
            logger.info('Started ThingsBoard Web UI Microservice.');
        }).on('error', async (error) => {
            logger.error('Failed to start ThingsBoard Web UI Microservice: %s', error.message);
            logger.error(error.stack);
            await exit(-1);
        });

        server.on('connection', connection => {
            connections.push(connection);
            connection.on('close', () => connections = connections.filter(curr => curr !== connection));
        });

    } catch (e: any) {
        logger.error('Failed to start ThingsBoard Web UI Microservice: %s', e.message);
        logger.error(e.stack);
        await exit(-1);
    }
})();

[`SIGINT`, `SIGUSR1`, `SIGUSR2`, `uncaughtException`, `SIGTERM`].forEach((eventType) => {
    process.once(eventType, async () => {
        logger.info(`${eventType} signal received`);
        await exit(0);
    });
})

process.on('exit', async (code: number) => {
    logger.info(`ThingsBoard Web UI Microservice has been stopped. Exit code: ${code}.`);
});

// absolute paths of the regular files under root
function listFiles(root: string): string[] {
    if (!fs.existsSync(root)) {
        return [];
    }
    return fs.readdirSync(root, {recursive: true, withFileTypes: true})
        .filter(entry => entry.isFile())
        .map(entry => path.join(entry.parentPath, entry.name));
}

function isHashedFile(root: string, file: string): boolean {
    return path.dirname(file) === root && hashedFileName.test(file);
}

// content hash of every non-hashed original, read through one reused buffer to keep startup memory flat
function hashUnversionedFiles(root: string, files: string[]): Map<string, string> {
    const hashes = new Map<string, string>();
    const buffer = Buffer.alloc(64 * 1024);
    for (const file of files) {
        if (isHashedFile(root, file) || precompressedEncodings.some(({ext}) => file.endsWith(ext))) {
            continue;
        }
        const hash = crypto.createHash('sha256');
        const fd = fs.openSync(file, 'r');
        try {
            let bytesRead: number;
            while ((bytesRead = fs.readSync(fd, buffer)) > 0) {
                hash.update(buffer.subarray(0, bytesRead));
            }
        } finally {
            fs.closeSync(fd);
        }
        hashes.set(file, hash.digest('base64url'));
    }
    return hashes;
}

function listPrecompressedFiles(root: string, files: string[]): PrecompressedVariant[] {
    const variants = precompressedEncodings.map(encoding => ({...encoding, files: new Set<string>()}));
    for (const file of files) {
        const variant = variants.find(({ext}) => file.endsWith(ext));
        variant?.files.add('/' + path.relative(root, file).slice(0, -variant.ext.length).split(path.sep).join('/'));
    }
    return variants;
}

function precompressedStatic(root: string, variants: PrecompressedVariant[],
                             setCacheHeaders: (res: ServerResponse, file: string, encoding?: string) => void): RequestHandler {
    return (req, res, next) => {
        if (req.method !== 'GET' && req.method !== 'HEAD') {
            return next();
        }
        let filePath: string;
        try {
            filePath = decodeURIComponent(req.path);
        } catch {
            return next();
        }
        const available = variants.filter(({files}) => files.has(filePath));
        if (!available.length) {
            return next();
        }
        res.vary('Accept-Encoding');
        // highest q wins; on a tie the server's order does, as browsers list gzip before br
        const encodings = available.map(({encoding}) => encoding);
        const best = new Negotiator(req).encoding([...encodings, 'identity'], {preferred: encodings});
        const variant = available.find(({encoding}) => encoding === best);
        if (!variant) {
            return next();
        }
        res.setHeader('Content-Encoding', variant.encoding);
        setCacheHeaders(res, path.join(root, filePath), variant.encoding);
        res.type(path.extname(filePath));
        res.sendFile(filePath + variant.ext, {root, lastModified: false}, (err?: NodeJS.ErrnoException & { status?: number }) => {
            // the client went away; express.static ignores these too
            if (!err || err.code === 'ECONNABORTED' || err.syscall === 'write') {
                return;
            }
            if (res.headersSent) {
                return next(err);
            }
            res.removeHeader('Content-Encoding');
            res.removeHeader('Cache-Control');
            res.removeHeader('ETag');
            // the copy was removed after startup: fall through to the original
            next(err.status === 404 ? undefined : err);
        });
    };
}

async function exit(status: number) {
    logger.info('Exiting with status: %d ...', status);
    if (server) {
        logger.info('Stopping HTTP Server...');
        connections.forEach(curr => curr.end(() => curr.destroy()));
        const _server = server;
        server = null;
        const serverClosePromise = new Promise<void>(
            (resolve, reject) => {
                _server.close((err) => {
                    logger.info('HTTP Server stopped.');
                    resolve();
                });
            }
        );
        await serverClosePromise;
    }
    process.exit(status);
}
