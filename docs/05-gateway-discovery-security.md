# Gateway, service discovery, central configuration, OAuth2 with Keycloak

**Modules:** [`platform/api-gateway`](../platform/api-gateway), [`platform/discovery-server`](../platform/discovery-server),
[`platform/config-server`](../platform/config-server), [`config-repo/`](../config-repo), Keycloak in
[`infra/`](../infra/keycloak/springverse-realm.json)

## The picture

```
                        ┌──────────────┐  1. password grant   ┌───────────────┐
   curl / browser ─────►│   Keycloak   │◄────────────────────│ client        │
                        │ :8180        │  2. access token     └──────┬────────┘
                        └──────┬───────┘                             │ 3. Authorization: Bearer <token>
                   signing keys│ (fetched once)                      ▼
                        ┌──────▼─────────────────────────────────────────────┐
                        │ api-gateway :8080                                  │
                        │  validate JWT → role rules → rate limit → route    │
                        └──────┬───────────────────────────┬─────────────────┘
                lb://order-service                    lb://product-service ...
                        │  (instances from Eureka)          │
                ┌───────▼────────┐                 ┌────────▼───────┐
                │ order-service  │ checks the token│ product-service│
                │ again + owner  │                 │                │
                └───────┬────────┘                 └────────┬───────┘
                        └────── register / heartbeat ───────┴──► discovery-server :8761 (Eureka)
                        └────── fetch configuration ─────────────► config-server :8888 ← config-repo/
```

## 1. Service discovery (Eureka)

[`DiscoveryServerApplication`](../platform/discovery-server/src/main/java/com/springverse/discovery/DiscoveryServerApplication.java)
is the registry. Every service registers under its `spring.application.name` on startup and sends a heartbeat
every 10 s (`config-repo/application.yml`). Instances that stop sending heartbeats are removed.

The gateway's routes use `lb://order-service`. Spring Cloud LoadBalancer asks Eureka for the instances and
picks them round-robin. Start a second order-service with `--server.port=8091` and it receives traffic without
any configuration change.

Local settings worth knowing (`discovery-server/application.yml`): self-preservation is off, so stopped
services disappear quickly; the registry's response cache refreshes every 5 s instead of 30 s. Dashboard:
http://localhost:8761

## 2. Central configuration (Config Server)

[`ConfigServerApplication`](../platform/config-server/src/main/java/com/springverse/config/ConfigServerApplication.java)
serves files from [`config-repo/`](../config-repo) (the `native` backend; production setups usually use a Git
repository). Each service imports it with:

```yaml
spring.config.import: optional:configserver:${CONFIG_SERVER_URL:http://localhost:8888}
```

Precedence, highest first:
1. `config-repo/<service>.yml`, e.g. `order-service.yml` (raises the outbox batch size to 200)
2. `config-repo/application.yml`, shared by all services (Eureka settings, `info.*`)
3. the service's own `application.yml`

`optional:` lets a service start without the config server, on its own defaults. Proof that it worked:
`/actuator/info` on any service shows `"config-source": "config-server (config-repo/application.yml)"`.
Tests disable both clients in `src/test/resources/application.properties`.

## 3. API gateway

[`api-gateway`](../platform/api-gateway) is Spring Cloud Gateway on WebFlux (Netty). Routes are in its
[`application.yml`](../platform/api-gateway/src/main/resources/application.yml):

| Path | Service |
|---|---|
| `/api/orders/**`, `/api/audit/**` | order-service |
| `/api/products/**` | product-service |
| `/api/notifications/**` | notification-service |
| `/api/analytics/**` | analytics-service |

Note the property prefix in Gateway 5: `spring.cloud.gateway.server.webflux.*` (older versions used
`spring.cloud.gateway.*`).

**Rate limiting at the edge:** the `RequestRateLimiter` filter keeps a token bucket per client in Redis
(10 requests/s, bursts of 20). The key is `user:<name>` for logged-in users and `ip:<address>` otherwise
([`RateLimitConfig`](../platform/api-gateway/src/main/java/com/springverse/gateway/RateLimitConfig.java)).
The same key is passed on as `X-Client-Id`, *replacing* whatever the client sent. Without that, product-service's
own limiter would see the gateway's address on every request and lump all users together. A client could also
pretend to be someone else by setting the header itself.

**Circuit breakers:** every route has a Resilience4j circuit breaker and a 5 s time limit. A slow, unreachable or
repeatedly failing service gets a clean 503/504 problem response from
[`FallbackController`](../platform/api-gateway/src/main/java/com/springverse/gateway/FallbackController.java).
See [06 – Observability and resilience](06-observability-resilience.md#2-resilience4j).

Redis is optional for the gateway: the limiter lets requests through when Redis is down, so the Redis health
check is switched off. Otherwise a Redis outage would mark the gateway DOWN.

## 4. Security: OAuth2 / JWT with Keycloak

**Keycloak** issues the tokens. The realm is imported from
[`springverse-realm.json`](../infra/keycloak/springverse-realm.json): roles `customer` and `admin`, users
`alice`/`alice` and `bob`/`bob` (customers) and `admin`/`admin`, and a public client `springverse-cli` that
allows the password grant for curl experiments. The password grant is deprecated in OAuth 2.1; real
front ends use the authorization code flow with PKCE.

**The gateway is a resource server**
([`SecurityConfig`](../platform/api-gateway/src/main/java/com/springverse/gateway/SecurityConfig.java)). For
each request it checks the token's signature with Keycloak's public keys (downloaded once from the issuer),
its expiry and its issuer. There is no session and no call to Keycloak per request. Rules:

| Request | Who |
|---|---|
| `GET /api/products/**` | anyone |
| `POST /api/products/*/reserve` | customer, admin |
| other `/api/products/**` | admin |
| `/api/analytics/**`, `/api/audit/**` | admin |
| everything else | any logged-in user |

**Keycloak roles → Spring authorities:** Keycloak puts roles in `realm_access.roles`, which Spring does not read
by default. [`KeycloakJwt`](../shared/common-lib/src/main/java/com/springverse/common/security/KeycloakJwt.java)
in common-lib maps them to `ROLE_customer` / `ROLE_admin` and uses `preferred_username` as the user name.
Both the reactive gateway and the servlet order-service use it. Spring Security 7 also adds a `FACTOR_BEARER`
authority that records *how* the user authenticated, for multi-factor rules.

**Defence in depth in order-service.** The gateway forwards the token unchanged, and order-service validates it
again ([`SecurityConfig`](../services/order-service/src/main/java/com/springverse/order/config/security/SecurityConfig.java)).
It also applies rules that need data and cannot be URL rules at the gateway
([`OrderController`](../services/order-service/src/main/java/com/springverse/order/order/OrderController.java)):
- a customer always orders for themselves: the customer id comes from the token, not the request body;
- a customer only sees and cancels their own orders; someone else's order returns 404, not 403, so order ids
  cannot be probed;
- an admin can act for any customer.

The other services trust the gateway for now. In production you would secure them the same way, or restrict
the network so only the gateway can reach them.

## 5. Tests (none need Docker)

| Test | Covers |
|---|---|
| [`GatewayRoutingAndSecurityTest`](../platform/api-gateway/src/test/java/com/springverse/gateway/GatewayRoutingAndSecurityTest.java) | routing through `lb://` (a stub HTTP server registered with the "simple" discovery client instead of Eureka), 401/403 rules, the `X-Client-Id` overwrite |
| [`OrderControllerSecurityTest`](../services/order-service/src/test/java/com/springverse/order/order/OrderControllerSecurityTest.java) | `@WebMvcTest`: token required, customer id from the token, ownership (404), admin rights, audit for admins only |
| [`KeycloakJwtTest`](../shared/common-lib/src/test/java/com/springverse/common/security/KeycloakJwtTest.java) | role and user name mapping |
| [`ConfigServerApplicationTest`](../platform/config-server/src/test/java/com/springverse/config/ConfigServerApplicationTest.java) | serves `config-repo`, service file before shared file |
| [`DiscoveryServerApplicationTest`](../platform/discovery-server/src/test/java/com/springverse/discovery/DiscoveryServerApplicationTest.java) | registry is up |

`mockJwt()` / `jwt()` from spring-security-test provide already-validated tokens, so Keycloak is not needed.

## Try it

```bash
docker compose -f infra/docker-compose.yml up -d
./mvnw install -DskipTests
# from the repository root (the config server reads ./config-repo):
./mvnw -pl platform/config-server spring-boot:run
./mvnw -pl platform/discovery-server spring-boot:run
./mvnw -pl platform/api-gateway spring-boot:run
./mvnw -pl services/order-service spring-boot:run      # and the other services

TOKEN=$(curl -s -d client_id=springverse-cli -d grant_type=password -d username=alice -d password=alice \
  http://localhost:8180/realms/springverse/protocol/openid-connect/token | jq -r .access_token)

curl localhost:8080/api/products/1                                    # public
curl -i localhost:8080/api/orders                                     # 401
curl -H "Authorization: Bearer $TOKEN" localhost:8080/api/orders      # alice's orders
curl -X POST localhost:8080/api/orders -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"items":[{"productId":"KB-001","quantity":1,"unitPrice":89.90}]}'
curl -i -H "Authorization: Bearer $TOKEN" localhost:8080/api/analytics/summary   # 403: admin only
```

Paste a token into https://jwt.io to see the claims (`preferred_username`, `realm_access.roles`, `iss`, `exp`).
