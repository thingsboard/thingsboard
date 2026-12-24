// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
import { HttpErrorResponse, HttpEvent, HttpEventType, HttpHandler, HttpInterceptor, HttpRequest } from '@angular/common/http';
import { Observable } from 'rxjs/internal/Observable';
import { DOCUMENT, Inject, Injectable } from '@angular/core';
import { AuthService } from '@core/auth/auth.service';
import { Constants } from '@shared/models/constants';
import { catchError, delay, finalize, mergeMap, switchMap, tap } from 'rxjs/operators';
import { of, throwError } from 'rxjs';
import { InterceptorConfig } from './interceptor-config';
import { Store } from '@ngrx/store';
import { AppState } from '@core/core.state';
import { ActionLoadFinish, ActionLoadStart } from './load.actions';
import { ActionNotificationHide, ActionNotificationShow } from '@app/core/notification/notification.actions';
import { DialogService } from '@core/services/dialog.service';
import { TranslateService } from '@ngx-translate/core';
import { parseHttpErrorMessage } from '@core/utils';
import { getInterceptorConfig } from './interceptor.util';
import { DomSanitizer } from '@angular/platform-browser';
import { SystemSetupService } from '@core/http/system-setup.service';
import { isSetupIncompleteError } from '@shared/models/system-setup.models';

const tmpHeaders = {};

const CONNECTION_ERROR = 'Unable to connect';

@Injectable()
export class GlobalHttpInterceptor implements HttpInterceptor {

  private AUTH_SCHEME = 'Bearer ';
  private AUTH_HEADER_NAME = 'X-Authorization';

  private activeRequests = 0;

  private connectionErrorShown = false;

  constructor(
    private store: Store<AppState>,
    private dialogService: DialogService,
    private translate: TranslateService,
    private authService: AuthService,
    private sanitizer: DomSanitizer,
    private systemSetupService: SystemSetupService,
    @Inject(DOCUMENT) private document: Document
  ) {
    this.document.defaultView?.addEventListener('online', () => this.connectionRestored());
  }

  intercept(req: HttpRequest<any>, next: HttpHandler): Observable<HttpEvent<any>> {
    if (req.url.startsWith('/api/')) {
      const config = getInterceptorConfig(req);
      this.updateLoadingState(config, true);
      let observable$: Observable<HttpEvent<any>>;
      if (this.isTokenBasedAuthEntryPoint(req.url)) {
        if (!AuthService.getJwtToken() && !this.authService.refreshTokenPending()) {
          observable$ = this.handleResponseError(req, next, new HttpErrorResponse({error: {message: 'Unauthorized!'}, status: 401}));
        } else if (!AuthService.isJwtTokenValid()) {
          observable$ = this.handleResponseError(req, next, new HttpErrorResponse({error: {refreshTokenPending: true}}));
        } else {
          observable$ = this.jwtIntercept(req, next);
        }
      } else {
        observable$ = this.handleRequest(this.addAcceptLanguageHeader(req), next);
      }
      return observable$.pipe(
        finalize(() => {
          if (req.url.startsWith('/api/')) {
            this.updateLoadingState(config, false);
          }
        })
      );
    } else {
      return next.handle(req);
    }
  }

  private jwtIntercept(req: HttpRequest<any>, next: HttpHandler): Observable<HttpEvent<any>> {
    const newReq = this.updateAuthorizationHeader(req);
    if (newReq) {
      return this.handleRequest(newReq, next);
    } else {
      return throwError(() => new Error('Could not get JWT token from store.'));
    }
  }

  private handleRequest(req: HttpRequest<any>, next: HttpHandler): Observable<HttpEvent<any>> {
    return next.handle(req).pipe(
      tap(event => {
        if (event.type === HttpEventType.ResponseHeader || event.type === HttpEventType.Response) {
          this.connectionRestored();
        }
      }),
      catchError((err) => {
        const errorResponse = err as HttpErrorResponse;
        return this.handleResponseError(req, next, errorResponse);
      }));
  }

  private handleResponseError(req: HttpRequest<any>, next: HttpHandler, errorResponse: HttpErrorResponse): Observable<HttpEvent<any>> {
    const config = getInterceptorConfig(req);
    let unhandled = false;
    const ignoreErrors = config.ignoreErrors;
    const resendRequest = config.resendRequest;
    const errorCode = errorResponse.error ? errorResponse.error.errorCode : null;
    if (errorResponse.status > 0) {
      this.connectionRestored();
    }
    if (errorResponse.error && errorResponse.error.refreshTokenPending ||
      errorResponse.status === 401 && req.url !== Constants.entryPoints.tokenRefresh) {
      if (errorResponse.error && errorResponse.error.refreshTokenPending ||
          errorCode && errorCode === Constants.serverErrorCode.jwtTokenExpired) {
          return this.refreshTokenAndRetry(req, next);
      } else if (errorCode !== Constants.serverErrorCode.credentialsExpired) {
        unhandled = true;
      }
    } else if (errorCode === Constants.serverErrorCode.subscriptionViolation) {
      if (!ignoreErrors) {
        this.dialogService.subscriptionViolation(errorResponse.error);
      }
    } else if (errorCode === Constants.serverErrorCode.entitiesLimitExceeded) {
      if (!ignoreErrors) {
        this.dialogService.entitiesLimitExceeded({...errorResponse.error, subscriptionViolation: false});
      }
    } else if (errorResponse.status === 429) {
      if (resendRequest) {
        return this.retryRequest(req, next);
      } else {
        unhandled = true;
      }
    } else if (errorResponse.status === 403) {
      // the session got the restricted token, in this tab or another one: the app moves to the acceptance page
      if (this.authService.isLegalAcceptanceRequired()) {
        this.authService.syncLegalAcceptance();
      } else if (!ignoreErrors) {
        this.dialogService.permissionDenied();
      }
    } else if (errorResponse.status === 423) {
      this.handleLock(errorResponse.error);
    } else if (errorResponse.status === 0 || errorResponse.status === -1) {
      if (!ignoreErrors) {
        this.connectionErrorShown = true;
        this.showError(CONNECTION_ERROR);
      }
    } else if (!(req.url.startsWith('/api/rpc') || req.url.startsWith('/api/plugins/rpc'))) {
      if (errorResponse.status === 404) {
        if (!ignoreErrors) {
          this.showError(req.method + ': ' + req.url + '<br/>' +
            errorResponse.status + ': ' + errorResponse.statusText);
        }
      } else {
        unhandled = true;
      }
    }

    if (unhandled && !ignoreErrors) {
      const errorMessageWithTimeout = parseHttpErrorMessage(errorResponse, this.translate, req.responseType, this.sanitizer);
      this.showError(errorMessageWithTimeout.message, errorMessageWithTimeout.timeout);
    }
    return throwError(() => errorResponse);
  }

  private retryRequest(req: HttpRequest<any>, next: HttpHandler): Observable<HttpEvent<any>> {
    const thisTimeout =  1000 + Math.random() * 3000;
    return of(null).pipe(
      delay(thisTimeout),
      mergeMap(() => this.jwtIntercept(req, next)
    ));
  }

  private refreshTokenAndRetry(req: HttpRequest<any>, next: HttpHandler): Observable<HttpEvent<any>> {
    return this.authService.refreshJwtToken().pipe(
      catchError((err: Error) => {
        this.authService.logout(true, true);
        const message = err ? err.message : 'Unauthorized!';
        return this.handleResponseError(req, next, new HttpErrorResponse({error: {message, timeout: 200}, status: 401}));
      }),
      switchMap(() => this.jwtIntercept(req, next)),
    );
  }

  private updateAuthorizationHeader(req: HttpRequest<any>): HttpRequest<any> {
    const jwtToken = AuthService.getJwtToken();
    if (jwtToken) {
      tmpHeaders[this.AUTH_HEADER_NAME] = `${this.AUTH_SCHEME}${jwtToken}`;
      const lang = this.document.documentElement.lang;
      if (lang) {
        tmpHeaders['Accept-Language'] = lang;
      } else {
        delete tmpHeaders['Accept-Language'];
      }
      req = req.clone({
        setHeaders: tmpHeaders
      });
      return req;
    } else {
      return null;
    }
  }

  private addAcceptLanguageHeader(req: HttpRequest<any>): HttpRequest<any> {
    const lang = this.document.documentElement.lang;
    if (lang) {
      return req.clone({
        setHeaders: {'Accept-Language': lang}
      });
    }
    return req;
  }

  private isTokenBasedAuthEntryPoint(url: string): boolean {
    return  url.startsWith('/api/') &&
      !url.startsWith(Constants.entryPoints.login) &&
      !url.startsWith(Constants.entryPoints.tokenRefresh) &&
      !url.startsWith(Constants.entryPoints.nonTokenBased);
  }

  private updateLoadingState(config: InterceptorConfig, isLoading: boolean) {
    if (!config.ignoreLoading) {
      if (isLoading) {
        this.activeRequests++;
      } else {
        this.activeRequests--;
      }
      if (this.activeRequests === 1 && isLoading) {
        this.store.dispatch(new ActionLoadStart());
      } else if (this.activeRequests === 0) {
        this.store.dispatch(new ActionLoadFinish());
      }
    }
  }

  private handleLock(error: any ) {
    if (isSetupIncompleteError(error)) {
      this.systemSetupService.handleSetupState(error.setupState);
    }
  }

  private connectionRestored(): void {
    if (this.connectionErrorShown) {
      this.connectionErrorShown = false;
      this.store.dispatch(new ActionNotificationHide({message: CONNECTION_ERROR}));
    }
  }

  private showError(error: string, timeout: number = 0) {
    setTimeout(() => {
      this.store.dispatch(new ActionNotificationShow({message: error, type: 'error'}));
    }, timeout);
  }
}
