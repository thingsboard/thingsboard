#
# SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
# SPDX-License-Identifier: BUSL-1.1
#

FROM thingsboard/node:${node.version}-trixie-slim

ARG TARGETPLATFORM
ARG DEBIAN_FRONTEND=noninteractive

ENV NODE_ENV production
ENV DOCKER_MODE true
# The browser is the chromium package of Debian, installed below
ENV CHROME_EXECUTABLE=/usr/bin/chromium

COPY start-web-report.sh /tmp/

WORKDIR ${pkg.installFolder}

# notice[s] is a pattern, so that the COPY works in a build without the third-party notices (-Dnotices.skip=false makes them)
COPY ["src/package.json", "src/yarn.lock", "LICENSE", "notice[s]/image/THIRD-PARTY-NOTICES", "./"]

COPY package/linux/conf ./conf
COPY package/linux/conf ./config
COPY ${pkg.name}.conf ./conf
COPY src/api ./api
COPY src/config ./config
COPY src/inspectorShim.js src/server.js ./

RUN apt-get update \
    && apt-get install -yq --no-install-recommends chromium fontconfig fonts-noto-cjk-extra fonts-roboto fonts-noto-color-emoji fonts-unifont \
    xfonts-scalable fonts-liberation fonts-ipafont-gothic fonts-wqy-zenhei fonts-tlwg-loma-otf fonts-freefont-ttf \
    && rm -rf /var/lib/apt/lists/* \
    && chmod a+x /tmp/*.sh \
    && mv /tmp/start-web-report.sh /usr/bin \
    && chown -R node:node ${pkg.installFolder} \
    && yarn install --production --frozen-lockfile --non-interactive --network-concurrency 4 --network-timeout 100000 --mutex network && yarn cache clean --all \
    && rm -rf /usr/local/lib/node_modules/npm /usr/local/bin/npm /usr/local/bin/npx

USER node

CMD ["start-web-report.sh"]
