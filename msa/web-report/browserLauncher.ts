// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { Browser, LaunchOptions, Page } from 'playwright-core';

type Candidate = { channel: 'chrome' } | { executablePath: string };

const LINUX_CHROMIUM = ['/usr/bin/chromium', '/usr/bin/chromium-browser'];
const PLAYWRIGHT_INSTALL_ADVICE = /\nRun "[^"]*playwright install [^"]*"/;

export interface BrowserLauncherParams {
    launch: (options: LaunchOptions) => Promise<Browser>;
    options: LaunchOptions;
    chromeExecutable: string | undefined;
    platform: NodeJS.Platform;
    exists: (path: string) => boolean;
    readBrowsersJson: () => any;
    log: {
        info: (message: string) => void;
        warn: (message: string) => void;
    };
}

export async function launchBrowser(params: BrowserLauncherParams): Promise<Browser> {
    const { launch, options, platform, log } = params;
    const candidates = findCandidates(params);
    log.info(`Browser candidates: ${candidates.map(describe).join(', ')}`);
    const failures: string[] = [];
    for (const candidate of candidates) {
        let browser: Browser | undefined;
        try {
            browser = await launch({ ...options, ...candidate });
            await checkRendering(browser, options.timeout);
            reportVersion(describe(candidate), browser.version(), params);
            return browser;
        } catch (e: any) {
            browser?.close().catch(() => {});
            const failure = `${describe(candidate)}: ${describeError(e)}`;
            failures.push(failure);
            if (failures.length < candidates.length) {
                log.warn(`Skipped ${failure}. Trying the next browser.`);
            }
        }
    }
    throw new Error(`No browser can render reports. Install Google Chrome${platform === 'win32' ? ' for all users' : ''}, ` +
        `or set CHROME_EXECUTABLE to a Chrome or Chromium executable.\n${failures.join('\n')}`);
}

function findCandidates({ chromeExecutable, platform, exists, log }: BrowserLauncherParams): Candidate[] {
    const executable = chromeExecutable?.trim();
    if (executable && exists(executable)) {
        return [{ executablePath: executable }];
    }
    if (executable) {
        log.warn(`CHROME_EXECUTABLE '${executable}' does not exist (Chromium bundled by a previous version?), ` +
            'using the installed browsers. Remove or fix CHROME_EXECUTABLE in the service configuration.');
    }
    const chromium = platform === 'linux' ? LINUX_CHROMIUM.filter(exists).map(path => ({ executablePath: path })) : [];
    return [{ channel: 'chrome' }, ...chromium];
}

function describe(candidate: Candidate): string {
    return 'channel' in candidate ? 'Google Chrome' : candidate.executablePath;
}

function describeError(e: any): string {
    return String(e?.message ?? e).replace(PLAYWRIGHT_INSTALL_ADVICE, '').trimEnd();
}

function reportVersion(name: string, version: string, { readBrowsersJson, log }: BrowserLauncherParams): void {
    const builtFor = readChromiumVersion(readBrowsersJson);
    log.info(`Selected browser: ${name}, version ${version || 'unknown'}. ` +
        `Playwright was built for Chromium ${builtFor ?? 'of an unknown version'}.`);
    if (builtFor && parseInt(version, 10) < parseInt(builtFor, 10) - 1) {
        log.warn(`${name} ${version} is older than Chromium ${builtFor}, which Playwright was built for. ` +
            'It passed the render check and will be used.');
    }
}

function readChromiumVersion(readBrowsersJson: () => any): string | undefined {
    try {
        return readBrowsersJson().browsers.find((browser: any) => browser.name === 'chromium')?.browserVersion;
    } catch {
        return undefined;
    }
}

async function checkRendering(browser: Browser, timeout: number | undefined): Promise<void> {
    let page: Page | undefined;
    const render = async () => {
        page = await browser.newPage();
        await page.setContent('<p>ok</p>');
        await page.pdf();
        await page.screenshot();
        await page.close();
    };
    try {
        await limitTime(render(), timeout);
    } catch (e) {
        page?.close().catch(() => {});
        throw e;
    }
}

async function limitTime(check: Promise<void>, timeout: number | undefined): Promise<void> {
    if (!timeout) {
        return check;
    }
    let timer: NodeJS.Timeout | undefined;
    const expired = new Promise<never>((_, reject) => {
        timer = setTimeout(() => reject(new Error(`the render check did not finish in ${timeout} ms`)), timeout);
    });
    try {
        await Promise.race([check, expired]);
    } finally {
        clearTimeout(timer);
    }
}
