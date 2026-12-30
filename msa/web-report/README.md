# thingsboard-web-report
Report service for generating ThingsBoard reports

The deb, rpm and Windows packages render reports with the **browser installed on the system**; they do not ship their own.
The Docker image contains the `chromium` package of Debian.

At startup the service tries the installed browsers in this order and uses the first one that can render:

1. `CHROME_EXECUTABLE`, if it is set and the file exists (see [Using another browser](#using-another-browser)).
   It is then the only browser the service tries.
2. Google Chrome at its standard location, resolved by Playwright (`channel: 'chrome'`): `/opt/google/chrome/chrome` on Linux,
   `Program Files` or `Program Files (x86)` on Windows, `/Applications/Google Chrome.app` on macOS.
3. Linux only: distro Chromium, `/usr/bin/chromium` or `/usr/bin/chromium-browser`.

For each browser the service runs a render check: it starts the browser, opens a small test page, makes a PDF and takes a
screenshot. If the browser does not start or fails the check, the service logs a warning with the browser and the reason
(`Skipped <browser>: <reason>. Trying the next browser.`) and tries the next one. When no browser is left, the service stops.
The error `No browser can render reports` lists the reason for each browser.

`browser.launchTimeout` (`BROWSER_LAUNCH_TIMEOUT`, 60 seconds by default) limits the start of each browser, and then its
render check, separately.

The log shows the version of the selected browser and the Chromium version Playwright was built for. An older browser is not
an error. If it is more than one major version behind, the service logs a warning and uses it, because it passed the
render check. The warning can also appear with the current Stable Chrome, because Playwright is built for a newer Chromium.

## Linux

The deb package has `google-chrome-stable | chromium (>= 1)` in `Pre-Depends`, the rpm package requires
`(google-chrome-stable or chromium)` (RHEL 8+). Either browser satisfies the dependency. The version in the deb dependency excludes Ubuntu's `chromium-browser`:
it is a snap transitional package that only provides `chromium` without a version, and a snap browser cannot be started
by a system service. On Ubuntu, install Google Chrome.

- Debian / Ubuntu, with Google Chrome (its package also adds Google's repository, so Chrome is updated with the system):

```
wget https://dl.google.com/linux/direct/google-chrome-stable_current_amd64.deb
sudo apt install ./google-chrome-stable_current_amd64.deb
sudo apt install ./tb-web-report.deb
```

  On Debian, `sudo apt install ./tb-web-report.deb` alone installs the distro `chromium` instead.

- Rocky Linux / AlmaLinux / RHEL, with Google Chrome (or `chromium` from EPEL):

```
sudo dnf install https://dl.google.com/linux/direct/google-chrome-stable_current_x86_64.rpm
sudo dnf install epel-release
sudo dnf install google-roboto-fonts google-noto-sans-cjk-ttc-fonts google-noto-emoji-color-fonts liberation-fonts
sudo dnf install ./tb-web-report.rpm
```

  `google-roboto-fonts` and `chromium` are in the EPEL repository, so enable EPEL first. On RHEL the `epel-release` package is not
  in the system repositories. Install it from the Fedora site instead (use the number of your RHEL version):

```
sudo dnf install https://dl.fedoraproject.org/pub/epel/epel-release-latest-9.noarch.rpm
```

  Version 10 of these systems has no `google-roboto-fonts` package, also not in EPEL. Leave it out of the command. Reports then use
  another font instead of Roboto, unless you install the Roboto font files yourself.

Install the service with `apt` / `dnf` as shown. `dpkg -i` and `rpm -U` do not install a browser. Without one they refuse the
package, and during an upgrade the installed version stays in place. Install a browser and run the command again.

### Fonts

For correct Roboto, CJK and emoji output the following fonts are recommended. The deb package lists them as `Recommends`,
so `apt` installs them by default (unless `--no-install-recommends` is used); on RHEL-like systems enable EPEL and install
them as shown above.

| Debian / Ubuntu | Rocky / Alma |
|---|---|
| `fonts-roboto` | `google-roboto-fonts` |
| `fonts-noto-cjk` | `google-noto-sans-cjk-ttc-fonts` |
| `fonts-noto-color-emoji` | `google-noto-emoji-color-fonts` |
| `fonts-liberation` | `liberation-fonts` |

## Windows

Install Google Chrome **for all users** before you install or upgrade the service. The installer does not check for a browser.

The service runs as LocalSystem and does not find Chrome that is installed for a single user. In this case, install Chrome for
all users.

## Docker

The image is published for `linux/amd64` and `linux/arm64`. It contains the `chromium` package of Debian, in the
version available when the image was built, and sets `CHROME_EXECUTABLE` to it. Nothing needs to be installed.

## Using another browser

`CHROME_EXECUTABLE` points the service to another Chrome or Chromium executable. The service then uses only this browser: if it
fails the render check, the service stops and does not try another one. If the file does not exist, the service logs a warning
and tries the installed browsers listed above.

- **Linux:** uncomment and set `CHROME_EXECUTABLE` in `/etc/tb-web-report/conf/tb-web-report.conf`, then restart the service.
- **Windows:** add `<env name="CHROME_EXECUTABLE" value="C:\path\to\chrome.exe" />` to `tb-web-report.xml` next to
  `install.bat`, then restart the service. Use a browser in a location managed by administrators, such as `Program Files`, and
  not in the profile of a user: the service runs under the system account and must not start a file that a user can change.

Microsoft Edge is not supported.

## Browser updates

The system browser is updated by the operating system, independently of the service. A running service keeps using the
browser it started and picks up the new version on its next restart (on Ubuntu, `needrestart` restarts it automatically
after the update), where the render check runs again. Keep the browser updated: it executes widget JavaScript, so it
should not run without security updates. Rendering is not pixel-identical across browser and font versions.

## Upgrading from versions with bundled Chromium

Previous versions shipped Chromium in `/usr/share/tb-web-report/chromium` and pointed `CHROME_EXECUTABLE` to it.

- **Linux:** install Google Chrome or distro Chromium before upgrading. Without a browser, `dpkg -i` and `rpm -U` refuse the
  upgrade and the old version keeps working.
- **Debian / Ubuntu:** the upgrade stops the service and does not start it again. Start it after the upgrade with
  `sudo systemctl start tb-web-report`.
- **Windows:** install Google Chrome for all users before upgrading. Otherwise the new version does not start, and reports stop
  working until a browser is installed.
- If you kept a modified `tb-web-report.conf` during the upgrade, it still points to the old Chromium path. The service
  logs a warning and uses the installed browser. Remove the line to stop the warning.
