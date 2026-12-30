// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import config from 'config';
import path from 'path';
import DailyRotateFile from 'winston-daily-rotate-file';
import { createLogger, format, Logger, transport, transports }  from 'winston';
const { combine, timestamp, label, printf, splat } = format;

const FLUSH_TIMEOUT_MS = 5000;

const loggers = new Set<Logger>();
const loggerTransports: Array<transport> = [];

if (process.env.NODE_ENV !== 'production' || process.env.DOCKER_MODE === 'true') {
    loggerTransports.push(new transports.Console({
        handleExceptions: true
    }));
} else {
    const filename = path.join(config.get('logger.path'), config.get('logger.filename'));
    const transport = new (DailyRotateFile)({
        filename: filename,
        datePattern: 'YYYY-MM-DD-HH',
        zippedArchive: true,
        maxSize: '20m',
        maxFiles: '14d',
        handleExceptions: true
    });
    loggerTransports.push(transport);
}

const tbFormat = printf(info => {
    let logMessage = `${info.timestamp} [${info.label}] ${info.level.toUpperCase()}: ${info.message}`;
    if (info.stack) {
        logMessage += ':\n' + info.stack;
    }
    return logMessage;
});

export function flushLogs(): Promise<void> {
    loggers.forEach(logger => logger.silent = true);
    const closing = loggerTransports
        .filter((transport): transport is DailyRotateFile => transport instanceof DailyRotateFile)
        .map(transport => new Promise<void>(resolve => {
            transport.once('finish', () => resolve());
            transport.close?.();
        }));
    const timeout = new Promise<void>(resolve => setTimeout(resolve, FLUSH_TIMEOUT_MS));
    return Promise.race([Promise.all(closing).then(() => undefined), timeout]);
}

export function _logger(moduleLabel: string) {
    const logger = createLogger({
        level: config.get('logger.level'),
        format:combine(
            splat(),
            label({ label: moduleLabel }),
            timestamp({format: 'YYYY-MM-DD HH:mm:ss,SSS'}),
            tbFormat
        ),
        transports: loggerTransports
    });
    loggers.add(logger);
    logger.once('close', () => loggers.delete(logger));
    return logger;
}
