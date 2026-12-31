#
# SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
# SPDX-License-Identifier: Apache-2.0
#

FROM thingsboard/node:${node.version}-trixie-slim

ENV NODE_ENV production
ENV DOCKER_MODE true

COPY start-web-ui.sh /tmp/

WORKDIR ${pkg.installFolder}

# notice[s] is a pattern, so that the COPY works in a build without the third-party notices (-Dnotices.skip=false makes them)
COPY ["src/package.json", "src/yarn.lock", "LICENSE", "notice[s]/image/THIRD-PARTY-NOTICES", "./"]

COPY package/linux/conf ./conf
COPY package/linux/conf ./config
COPY web ./web
COPY src/config ./config
COPY src/server.js ./

RUN chmod a+x /tmp/*.sh \
    && mv /tmp/start-web-ui.sh /usr/bin \
    && chown -R node:node ${pkg.installFolder} \
    && yarn install --production --frozen-lockfile --non-interactive --network-concurrency 4 --network-timeout 100000 --mutex network && yarn cache clean --all \
    && rm -rf /usr/local/lib/node_modules/npm /usr/local/bin/npm /usr/local/bin/npx

USER node

CMD ["start-web-ui.sh"]
