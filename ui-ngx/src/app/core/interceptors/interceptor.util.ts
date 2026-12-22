// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
import { HttpRequest } from '@angular/common/http';
import { InterceptorConfig } from '@core/interceptors/interceptor-config';
import { InterceptorHttpParams } from '@core/interceptors/interceptor-http-params';
import { Constants } from '@shared/models/constants';

const internalUrlPrefixes = [
  '/api/auth/token',
  '/api/rpc'
];

export const getInterceptorConfig = (req: HttpRequest<unknown>): InterceptorConfig => {
  let config: InterceptorConfig;
  if (req.params && req.params instanceof InterceptorHttpParams) {
    config = (req.params as InterceptorHttpParams).interceptorConfig;
  } else {
    config = new InterceptorConfig();
  }
  if (isInternalUrlPrefix(req.url)) {
    config.ignoreLoading = true;
  }
  return config;
};

const isInternalUrlPrefix = (url: string): boolean => {
  for (const prefix of internalUrlPrefixes) {
    if (url.startsWith(prefix)) {
      return true;
    }
  }
  return false;
};

// Errors that GlobalHttpInterceptor.handleResponseError shows as a dedicated dialog; keep the two in sync.
export const isHandledByGlobalInterceptor = (err: any): boolean => {
  const errorCode = err?.error?.errorCode;
  return !!err?.error?.trendzUnavailableReason
    || errorCode === Constants.serverErrorCode.subscriptionViolation
    || errorCode === Constants.serverErrorCode.entitiesLimitExceeded;
};
