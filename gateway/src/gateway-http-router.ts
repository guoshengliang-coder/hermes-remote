import type { IncomingMessage, ServerResponse } from "node:http";
import type { AccountGatewayControl } from "./account/account-runtime.js";
import { AccountModeError, accountErrors, type AccountPrincipal } from "./account/model.js";
import {
  browserResponseHeaders,
  browserRouteBodyAllowed,
  browserRouteFor,
  type WebDeviceAccess,
} from "./account/web-device-access.js";
import type { ConnectorRegistry } from "./connector-registry.js";
import type { HttpTunnelBroker } from "./http-tunnel-broker.js";
import type { GatewayLogger } from "./gateway-log.js";
import { firstHeader, readRequestBody, sendHttpError } from "./http-utils.js";
import type { LifecycleEventStore } from "./lifecycle-event-store.js";
import { handleAccountMobileEvents, handleLegacyMobileEvents } from "./mobile-event-handler.js";
import type { ServerReleaseController } from "./server-release.js";
import type { WebAppHost } from "./web-app-host.js";
import { RESEND_WEBHOOK_PATH } from "./account/resend-webhook-controller.js";
import { ArtifactDownloadBroker } from "./artifact-download-broker.js";
import { ARTIFACT_DOWNLOADS_PATH } from "@hermes-remote/protocol";

interface HttpConnector {
  socket: import("ws").WebSocket;
  deviceId: string;
  routingKey: string;
}

interface AccountHttpController {
  handle(request: IncomingMessage, response: ServerResponse, url: URL): Promise<void>;
}

interface ResendWebhookController {
  handle(request: IncomingMessage, response: ServerResponse): Promise<void>;
}

interface GatewayHttpRouterOptions<TConnector extends HttpConnector> {
  accountController: AccountHttpController;
  resendWebhook?: ResendWebhookController;
  accountControl?: AccountGatewayControl;
  appToken: string;
  defaultDeviceId: string;
  maxBodyBytes: number;
  connectorRegistry: ConnectorRegistry<TConnector>;
  lifecycleEvents: LifecycleEventStore;
  httpTunnels: HttpTunnelBroker;
  fileDownloads?: ArtifactDownloadBroker;
  resolveAccountConnector(authorization: string, deviceId?: string): Promise<TConnector>;
  resolveAccountConnectorFor(principal: AccountPrincipal, deviceId?: string): Promise<TConnector>;
  sendAccountError(response: ServerResponse, error: unknown): void;
  tokensEqual(actual: string, expected: string): boolean;
  serverRelease: ServerReleaseController;
  webApp?: WebAppHost;
  log?: GatewayLogger;
}

/** A browser's session-management body is a few fields; anything bigger is not one. */
const BROWSER_BODY_LIMIT = 4 * 1024;

export class GatewayHttpRouter<TConnector extends HttpConnector> {
  constructor(private readonly options: GatewayHttpRouterOptions<TConnector>) {}

  async handle(request: IncomingMessage, response: ServerResponse): Promise<void> {
    const url = new URL(request.url ?? "/", `http://${request.headers.host ?? "localhost"}`);
    if (await this.options.fileDownloads?.accept(request, response, url)) return;
    if (await this.options.serverRelease.handle(request, response, url)) return;
    if (this.options.webApp?.handles(url)) {
      await this.options.webApp.handle(request, response, url);
      return;
    }
    if (url.pathname === RESEND_WEBHOOK_PATH && this.options.resendWebhook) {
      await this.options.resendWebhook.handle(request, response);
      return;
    }
    let deviceApiRoute: ReturnType<typeof accountDeviceApiRoute>;
    try {
      deviceApiRoute = accountDeviceApiRoute(url);
    } catch (error) {
      this.options.sendAccountError(response, error);
      return;
    }
    const webDeviceAccess = this.options.accountControl?.webDeviceAccess;
    const webCookie = webDeviceAccess?.presents(request) ?? false;
    if (webCookie && firstHeader(request, "authorization")
        && (deviceApiRoute || url.pathname.startsWith("/api/"))) {
      this.options.sendAccountError(response, accountErrors.invalidRequest(
        "Account authorization and a Web session cookie cannot be used together.",
      ));
      return;
    }
    if (deviceApiRoute && webDeviceAccess && webCookie) {
      await this.forwardBrowser(request, response, deviceApiRoute, webDeviceAccess);
      return;
    }
    if (deviceApiRoute) {
      const authorization = firstHeader(request, "authorization");
      if (!authorization) {
        this.options.sendAccountError(response, accountErrors.sessionExpired());
        return;
      }
      if (firstHeader(request, "x-hermes-session-token")) {
        this.options.sendAccountError(response, accountErrors.invalidRequest(
          "Device-scoped routes require account authorization only.",
        ));
        return;
      }
      try {
        await this.requirePreferenceOwner(request, deviceApiRoute.targetUrl, authorization, deviceApiRoute.deviceId);
        const connector = await this.options.resolveAccountConnector(
          authorization,
          deviceApiRoute.deviceId,
        );
        await this.forwardDevice(request, response, deviceApiRoute.targetUrl, connector, async () => {
          const current = await this.options.resolveAccountConnector(authorization, connector.deviceId);
          if (current.socket !== connector.socket) throw new Error("file_device_changed");
        });
      } catch (error) {
        this.options.sendAccountError(response, error);
      }
      return;
    }
    if (url.pathname.startsWith("/v2/") || url.pathname === "/account"
        || url.pathname.startsWith("/account/")) {
      await this.options.accountController.handle(request, response, url);
      return;
    }
    if (url.pathname === "/health") {
      response.writeHead(200, { "content-type": "application/json" });
      // `connectors` stays for existing probes. `devices` lists currently connected legacy Macs;
      // the Relay deliberately has no persistence for previously seen devices.
      response.end(JSON.stringify({
        ok: true,
        connectors: this.options.connectorRegistry.legacyCount,
        devices: [...this.options.connectorRegistry.legacyDeviceIds()]
          .map((deviceId) => ({ deviceId, online: true })),
      }));
      return;
    }

    if (!url.pathname.startsWith("/api/")) {
      sendHttpError(response, 404, "not_found");
      return;
    }

    const authorization = firstHeader(request, "authorization");
    const legacyToken = firstHeader(request, "x-hermes-session-token");
    if (!authorization && !legacyToken && webDeviceAccess && webCookie
        && url.pathname.startsWith("/api/mobile/events")) {
      await handleAccountMobileEvents(
        request,
        response,
        url,
        () => webDeviceAccess.authenticateRequest(request),
        this.options.accountControl,
        this.options.maxBodyBytes,
        this.options.sendAccountError,
      );
      return;
    }
    let connector: TConnector;
    if (authorization) {
      if (legacyToken) {
        this.options.sendAccountError(response, accountErrors.invalidRequest(
          "Account and legacy credentials cannot be used together.",
        ));
        return;
      }
      if (url.pathname.startsWith("/api/mobile/events")) {
        await handleAccountMobileEvents(
          request,
          response,
          url,
          (control) => control.authenticate(authorization),
          this.options.accountControl,
          this.options.maxBodyBytes,
          this.options.sendAccountError,
        );
        return;
      }
      try {
        await this.requirePreferenceOwner(request, url, authorization);
        connector = await this.options.resolveAccountConnector(authorization);
      } catch (error) {
        this.options.sendAccountError(response, error);
        return;
      }
    } else {
      if (!legacyToken || !this.options.tokensEqual(legacyToken, this.options.appToken)) {
        sendHttpError(response, 401, "unauthorized");
        return;
      }
      const deviceId = firstHeader(request, "x-hermes-device-id")
        ?? this.options.defaultDeviceId;
      const legacyConnector = this.options.connectorRegistry.getLegacy(deviceId);
      if (!legacyConnector) {
        sendHttpError(response, 503, "device_offline");
        return;
      }
      connector = legacyConnector;
    }

    // Relay-owned lifecycle endpoints remain available while the Mac is offline and are never
    // forwarded through the Connector to Hermes.
    if (url.pathname.startsWith("/api/mobile/events")) {
      await handleLegacyMobileEvents(
        request,
        response,
        url,
        this.options.lifecycleEvents,
        this.options.maxBodyBytes,
      );
      return;
    }

    await this.forwardDevice(request, response, url, connector, authorization ? async () => {
      const current = await this.options.resolveAccountConnector(authorization, connector.deviceId);
      if (current.socket !== connector.socket) throw new Error("file_device_changed");
    } : async () => {
      if (this.options.connectorRegistry.getLegacy(connector.deviceId)?.socket !== connector.socket) {
        throw new Error("file_device_changed");
      }
    });
  }

  private async requirePreferenceOwner(request: IncomingMessage, url: URL, authorization?: string, deviceId?: string, principal?: AccountPrincipal): Promise<void> {
    if (url.pathname !== "/api/model/preferences" || ["GET", "HEAD", "OPTIONS"].includes(request.method ?? "GET")) return;
    const control = this.options.accountControl;
    if (!control) throw accountErrors.featureDisabled();
    const actor = principal ?? await control.authenticate(authorization);
    const device = await control.resolveDevice(actor, deviceId);
    if (device.access !== "owner") throw new AccountModeError(403, "HR-MODEL-003",
      "共享访客不能修改设备主人的模型偏好。 / Shared guests cannot change the device owner's model preferences.", false, "none");
  }

  private async forwardDevice(
    request: IncomingMessage, response: ServerResponse, url: URL, connector: TConnector,
    revalidate: () => Promise<void>,
  ): Promise<void> {
    const downloads = this.options.fileDownloads;
    if (downloads?.handles(url)) { downloads.forward(request, response, url, connector, revalidate); return; }
    await this.options.httpTunnels.forward(request, response, url, connector,
      downloads && (url.pathname === ARTIFACT_DOWNLOADS_PATH || (url.pathname === "/api/files" && request.method === "HEAD"))
        ? (headers) => ({ ...headers, ...((url.pathname === ARTIFACT_DOWNLOADS_PATH || headers["x-hermes-max-download-bytes"])
          ? { "x-hermes-file-channel": "1", "x-hermes-file-concurrency": String(downloads.maxConcurrentRanges) } : {}) }) : undefined);
  }

  private async forwardBrowser(
    request: IncomingMessage,
    response: ServerResponse,
    route: { deviceId: string; targetUrl: URL },
    webDeviceAccess: WebDeviceAccess,
  ): Promise<void> {
    try {
      if (firstHeader(request, "x-hermes-session-token")) {
        throw accountErrors.invalidRequest("Device-scoped routes require account authorization only.");
      }
      const principal = await webDeviceAccess.authenticateRequest(request);
      const apiPath = route.targetUrl.pathname;
      const allowed = browserRouteFor(request.method, route.targetUrl);
      if (!allowed) throw accountErrors.webRouteUnavailable();
      if (!browserRouteBodyAllowed(allowed, request.headers)) throw accountErrors.webRouteUnavailable();
      let body: Buffer | undefined;
      if (allowed.body) {
        // Read and check the body here; the exact bytes that passed are what gets forwarded. A
        // declared oversize body is refused with a coded answer before anything is read.
        if (Number(firstHeader(request, "content-length") ?? 0) > BROWSER_BODY_LIMIT) throw accountErrors.webRouteUnavailable();
        try {
          body = await readRequestBody(request, BROWSER_BODY_LIMIT);
        } catch {
          throw accountErrors.webRouteUnavailable();
        }
        let parsed: unknown;
        try {
          parsed = JSON.parse(body.toString("utf8"));
        } catch {
          throw accountErrors.webRouteUnavailable();
        }
        if (!allowed.body(parsed)) throw accountErrors.webRouteUnavailable();
      } else if (request.method === "DELETE" && Number(firstHeader(request, "content-length") ?? 0) > 0) {
        throw accountErrors.webRouteUnavailable();
      }
      await this.requirePreferenceOwner(request, route.targetUrl, undefined, route.deviceId, principal);
      const connector = await this.options.resolveAccountConnectorFor(principal, route.deviceId);
      if (allowed.audit) {
        this.options.log?.info("web.session.manage", {
          action: allowed.audit,
          installationId: principal.installation.id,
          device: route.deviceId,
          path: apiPath,
        });
      }
      await this.options.httpTunnels.forward(
        request,
        response,
        route.targetUrl,
        connector,
        (headers) => browserResponseHeaders(apiPath, headers),
        body,
        false, // Keep browser refresh and cache semantics unchanged.
      );
    } catch (error) {
      this.options.sendAccountError(response, error);
    }
  }
}

function accountDeviceApiRoute(url: URL): { deviceId: string; targetUrl: URL } | undefined {
  const match = /^\/v2\/devices\/([^/]+)\/api(\/.*)?$/.exec(url.pathname);
  if (!match) return undefined;
  try {
    const deviceId = decodeURIComponent(match[1]);
    if (deviceId.length < 1 || deviceId.length > 128 || /[\u0000-\u001f\u007f]/.test(deviceId)) {
      throw new Error("invalid_device_id");
    }
    const targetUrl = new URL(url);
    targetUrl.pathname = `/api${match[2] ?? ""}`;
    return { deviceId, targetUrl };
  } catch {
    throw accountErrors.invalidRequest("deviceId is invalid.");
  }
}
