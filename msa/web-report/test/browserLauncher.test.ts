// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { describe, it } from 'node:test';
import { strict as assert } from 'node:assert';
import { Browser, LaunchOptions } from 'playwright-core';
import { BrowserLauncherParams, launchBrowser } from '../browserLauncher';

const CHROME = 'Google Chrome';
const CHROMIUM = '/usr/bin/chromium';
const CHROMIUM_BROWSER = '/usr/bin/chromium-browser';

interface FakeBehavior {
    version?: string;
    newPage?: () => Promise<void>;
    pdf?: () => Promise<void>;
    screenshot?: () => Promise<void>;
    closePage?: () => Promise<void>;
    close?: () => Promise<void>;
}

function fakeBrowser(behavior: FakeBehavior = {}) {
    const state = { closed: false, pagesOpened: 0, pageClosed: false };
    const page = {
        setContent: async () => {},
        pdf: async () => behavior.pdf?.(),
        screenshot: async () => behavior.screenshot?.(),
        close: async () => {
            state.pageClosed = true;
            await behavior.closePage?.();
        }
    };
    const browser = {
        version: () => behavior.version ?? '156.0.8078.4',
        newPage: async () => {
            await behavior.newPage?.();
            state.pagesOpened++;
            return page;
        },
        close: async () => {
            state.closed = true;
            await behavior.close?.();
        }
    } as unknown as Browser;
    return { browser, state };
}

const hang = () => new Promise<void>(() => {});

const failWith = (message: string) => async () => {
    throw new Error(message);
};

type FakeBrowser = ReturnType<typeof fakeBrowser>;

function launcher(installed: Record<string, FakeBrowser | Error>, params: Partial<BrowserLauncherParams> = {}) {
    const launched: string[] = [];
    const infos: string[] = [];
    const warnings: string[] = [];
    const start = () => launchBrowser({
        launch: async (options: LaunchOptions) => {
            const name = options.channel === 'chrome' ? CHROME : options.executablePath!;
            launched.push(name);
            const result = installed[name] ?? new Error(`${name} is not found`);
            if (result instanceof Error) {
                throw result;
            }
            return result.browser;
        },
        options: { headless: true, timeout: 1000 },
        chromeExecutable: undefined,
        platform: 'linux',
        exists: path => path in installed,
        readBrowsersJson: () => ({ browsers: [
            { name: 'chromium-headless-shell', browserVersion: '140.0.1.2' },
            { name: 'chromium', browserVersion: '156.0.8078.4' }
        ] }),
        log: { info: message => infos.push(message), warn: message => warnings.push(message) },
        ...params
    });
    return { start, launched, infos, warnings };
}

describe('browser candidates', () => {
    it('uses an existing CHROME_EXECUTABLE', async () => {
        const custom = fakeBrowser();
        const { start, launched, warnings } = launcher({ '/opt/chrome': custom, [CHROME]: fakeBrowser() },
            { chromeExecutable: ' /opt/chrome ' });
        assert.equal(await start(), custom.browser);
        assert.deepEqual(launched, ['/opt/chrome']);
        assert.deepEqual(warnings, []);
    });

    it('warns about a missing CHROME_EXECUTABLE and uses the installed browsers', async () => {
        const chrome = fakeBrowser();
        const { start, launched, warnings } = launcher({ [CHROME]: chrome },
            { chromeExecutable: '/usr/share/tb-web-report/chromium/chrome' });
        assert.equal(await start(), chrome.browser);
        assert.deepEqual(launched, [CHROME]);
        assert.equal(warnings.length, 1);
        assert.match(warnings[0], /CHROME_EXECUTABLE '\/usr\/share\/tb-web-report\/chromium\/chrome' does not exist/);
    });

    it('ignores a blank CHROME_EXECUTABLE', async () => {
        const chrome = fakeBrowser();
        const { start, launched, warnings } = launcher({ [CHROME]: chrome }, { chromeExecutable: '  ' });
        assert.equal(await start(), chrome.browser);
        assert.deepEqual(launched, [CHROME]);
        assert.deepEqual(warnings, []);
    });

    it('tries Google Chrome and then every installed Chromium on Linux', async () => {
        const { start, launched } = launcher({
            [CHROMIUM]: new Error('no display'),
            [CHROMIUM_BROWSER]: new Error('no display')
        });
        await assert.rejects(start());
        assert.deepEqual(launched, [CHROME, CHROMIUM, CHROMIUM_BROWSER]);
    });

    it('leaves out a Chromium that is not installed', async () => {
        const { start, launched } = launcher({ [CHROMIUM_BROWSER]: new Error('no display') });
        await assert.rejects(start());
        assert.deepEqual(launched, [CHROME, CHROMIUM_BROWSER]);
    });

    for (const platform of ['win32', 'darwin'] as const) {
        it(`tries only Google Chrome on ${platform}`, async () => {
            const { start, launched } = launcher({ [CHROMIUM]: fakeBrowser() }, { platform });
            await assert.rejects(start());
            assert.deepEqual(launched, [CHROME]);
        });
    }
});

describe('fallback', () => {
    it('uses Chromium with a warning when Google Chrome does not start', async () => {
        const chromium = fakeBrowser();
        const { start, warnings } = launcher({ [CHROME]: new Error('chrome crashed'), [CHROMIUM]: chromium });
        assert.equal(await start(), chromium.browser);
        assert.equal(warnings.length, 1);
        assert.match(warnings[0], /Google Chrome: chrome crashed/);
    });

    it('leaves the install advice of Playwright out of the reason', async () => {
        const notFound = "browserType.launch: Chromium distribution 'chrome' is not found at /opt/google/chrome/chrome";
        const missing = new Error(`${notFound}\nRun "npx playwright install chrome"`);
        const { start, warnings } = launcher({ [CHROME]: missing, [CHROMIUM]: fakeBrowser() });
        await start();
        assert.deepEqual(warnings, [`Skipped Google Chrome: ${notFound}. Trying the next browser.`]);
        await assert.rejects(launcher({ [CHROME]: missing }).start(), (error: Error) => {
            assert.ok(error.message.endsWith(`\nGoogle Chrome: ${notFound}`));
            return true;
        });
    });

    it('keeps the end of the warning on the last line of the reason', async () => {
        const reason = 'browserType.launch: Timeout 60000ms exceeded.\nCall log:\n  - <launched> pid=42';
        const { start, warnings } = launcher({ [CHROME]: new Error(`${reason}\n`), [CHROMIUM]: fakeBrowser() });
        await start();
        assert.deepEqual(warnings, [`Skipped Google Chrome: ${reason}. Trying the next browser.`]);
    });

    it('does not replace a CHROME_EXECUTABLE that does not start', async () => {
        const { start, launched } = launcher({ '/opt/chrome': new Error('custom crashed'), [CHROME]: fakeBrowser() },
            { chromeExecutable: '/opt/chrome' });
        await assert.rejects(start(), /\/opt\/chrome: custom crashed/);
        assert.deepEqual(launched, ['/opt/chrome']);
    });

    it('fails with the reason of every browser', async () => {
        const { start } = launcher({ [CHROME]: new Error('chrome crashed'), [CHROMIUM]: new Error('chromium crashed') });
        await assert.rejects(start(), (error: Error) => {
            assert.match(error.message, /Install Google Chrome, or set CHROME_EXECUTABLE/);
            assert.match(error.message, /Google Chrome: chrome crashed/);
            assert.match(error.message, /\/usr\/bin\/chromium: chromium crashed/);
            return true;
        });
    });

    it('asks for Google Chrome for all users on Windows', async () => {
        const { start } = launcher({}, { platform: 'win32' });
        await assert.rejects(start(), /Install Google Chrome for all users, or set CHROME_EXECUTABLE/);
    });
});

describe('render check', () => {
    it('closes the page of an accepted browser and keeps the browser open', async () => {
        const chrome = fakeBrowser();
        const { start } = launcher({ [CHROME]: chrome });
        await start();
        assert.deepEqual(chrome.state, { closed: false, pagesOpened: 1, pageClosed: true });
    });

    const failures: [string, FakeBehavior, RegExp][] = [
        ['the PDF fails', { pdf: failWith('pdf failed') }, /Google Chrome: pdf failed/],
        ['the screenshot fails', { screenshot: failWith('screenshot failed') }, /Google Chrome: screenshot failed/],
        ['the PDF hangs', { pdf: hang }, /Google Chrome: .*did not finish in 20 ms/],
        ['the screenshot hangs', { screenshot: hang }, /Google Chrome: .*did not finish in 20 ms/],
        ['closing the page hangs', { closePage: hang }, /Google Chrome: .*did not finish in 20 ms/]
    ];
    for (const [title, behavior, reason] of failures) {
        it(`moves on to the next browser when ${title}`, async () => {
            const chrome = fakeBrowser(behavior);
            const chromium = fakeBrowser();
            const { start, warnings } = launcher({ [CHROME]: chrome, [CHROMIUM]: chromium }, { options: { timeout: 20 } });
            assert.equal(await start(), chromium.browser);
            assert.equal(warnings.length, 1);
            assert.match(warnings[0], reason);
            assert.deepEqual(chrome.state, { closed: true, pagesOpened: 1, pageClosed: true });
        });
    }

    it('moves on to the next browser when no page opens in time', async () => {
        const chrome = fakeBrowser({ newPage: hang });
        const chromium = fakeBrowser();
        const { start, warnings } = launcher({ [CHROME]: chrome, [CHROMIUM]: chromium }, { options: { timeout: 20 } });
        assert.equal(await start(), chromium.browser);
        assert.match(warnings[0], /Google Chrome: .*did not finish in 20 ms/);
        assert.equal(chrome.state.closed, true);
    });

    it('limits the whole check and not each step', async () => {
        const slow = () => new Promise<void>(resolve => setTimeout(resolve, 60));
        const chrome = fakeBrowser({ pdf: slow, screenshot: slow });
        const { start } = launcher({ [CHROME]: chrome }, { options: { timeout: 100 } });
        await assert.rejects(start(), /did not finish in 100 ms/);
    });

    it('has no limit when the launch timeout is 0', async () => {
        const chrome = fakeBrowser({ pdf: () => new Promise<void>(resolve => setTimeout(resolve, 20)) });
        const { start } = launcher({ [CHROME]: chrome }, { options: { timeout: 0 } });
        assert.equal(await start(), chrome.browser);
    });

    const closeProblems: [string, FakeBehavior][] = [
        ['fails', { closePage: failWith('page close failed'), close: failWith('browser close failed') }],
        ['hangs', { closePage: hang, close: hang }]
    ];
    for (const [title, behavior] of closeProblems) {
        it(`keeps the reason and tries the next browser when closing ${title}`, async () => {
            const chrome = fakeBrowser({ ...behavior, pdf: failWith('pdf failed') });
            const chromium = fakeBrowser();
            const { start, warnings } = launcher({ [CHROME]: chrome, [CHROMIUM]: chromium });
            assert.equal(await start(), chromium.browser);
            assert.equal(warnings.length, 1);
            assert.match(warnings[0], /Google Chrome: pdf failed/);
            assert.equal(chrome.state.closed, true);
        });
    }

    it('does not replace a CHROME_EXECUTABLE that cannot render', async () => {
        const custom = fakeBrowser({ pdf: failWith('pdf failed') });
        const { start, launched } = launcher({ '/opt/chrome': custom, [CHROME]: fakeBrowser() },
            { chromeExecutable: '/opt/chrome' });
        await assert.rejects(start(), /\/opt\/chrome: pdf failed/);
        assert.deepEqual(launched, ['/opt/chrome']);
        assert.equal(custom.state.closed, true);
    });
});

describe('browser version', () => {
    it('logs the version of the browser and the Chromium version Playwright was built for', async () => {
        const { start, infos, warnings } = launcher({ [CHROME]: fakeBrowser({ version: '156.0.8100.7' }) });
        await start();
        assert.equal(infos.filter(info => info.includes('156.0.8100.7') && info.includes('156.0.8078.4')).length, 1);
        assert.deepEqual(warnings, []);
    });

    it('warns about an older browser and uses it', async () => {
        const chrome = fakeBrowser({ version: '154.0.7000.1' });
        const { start, warnings } = launcher({ [CHROME]: chrome });
        assert.equal(await start(), chrome.browser);
        assert.equal(warnings.length, 1);
        assert.match(warnings[0], /Google Chrome 154\.0\.7000\.1 is older than Chromium 156\.0\.8078\.4/);
        assert.match(warnings[0], /passed the render check/);
        assert.doesNotMatch(warnings[0], /update|install/i);
    });

    for (const version of ['155.0.7000.1', '156.0.8078.4', '190.0.1.1', 'HeadlessChrome', '']) {
        it(`uses a browser of version '${version}' without a warning`, async () => {
            const chrome = fakeBrowser({ version });
            const { start, warnings } = launcher({ [CHROME]: chrome });
            assert.equal(await start(), chrome.browser);
            assert.deepEqual(warnings, []);
        });
    }

    const unreadable: [string, () => any][] = [
        ['cannot be read', () => { throw new Error('ENOENT'); }],
        ['has no Chromium', () => ({ browsers: [{ name: 'firefox', browserVersion: '140.0' }] })]
    ];
    for (const [title, readBrowsersJson] of unreadable) {
        it(`uses the browser when the browser list of Playwright ${title}`, async () => {
            const chrome = fakeBrowser({ version: '100.0.1.1' });
            const { start, infos, warnings } = launcher({ [CHROME]: chrome }, { readBrowsersJson });
            assert.equal(await start(), chrome.browser);
            assert.equal(infos.filter(info => info.includes('100.0.1.1')).length, 1);
            assert.deepEqual(warnings, []);
        });
    }

    it('does not warn about the version of a browser that cannot render', async () => {
        const { start, warnings } = launcher({
            [CHROME]: fakeBrowser({ version: '100.0.1.1', pdf: failWith('pdf failed') }),
            [CHROMIUM]: fakeBrowser()
        });
        await start();
        assert.equal(warnings.length, 1);
        assert.match(warnings[0], /pdf failed/);
    });
});
