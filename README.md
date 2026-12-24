# ServiceFlow

**See how your Spring Boot services call each other, live.** Add one dependency and a few properties: ServiceFlow records the HTTP calls between your services and draws them as a map, with every request, its timing and (optionally) its headers and bodies one click away. Secrets are masked before anything leaves the process.

Docs and a 10-minute quickstart: **https://serviceflow.uz**

## Features

**Service map**
- Live map of services and the calls between them; failed calls turn red, new calls pulse.
- Click a service to see what it received and what it sent; click a request for headers, bodies, status and timing; **Open trace** follows one request across all services.
- Many services? The map wraps into rows to fit your window, and you can **drag services** where you want them. They never land on top of each other, and your layout is remembered in the browser (**Reset layout** brings back the automatic one).
- Calls to something that is not instrumented still show up, as dashed nodes.
- **API gateways:** `serviceflow.peer-names` and `serviceflow.peer-path-depth` split one gateway host into the services behind it (`api.example.com/gw/orders`, `api.example.com/gw/billing`, ...).

**Starter (one jar for Spring Boot 3 and 4)**
- Records inbound requests (servlet filter) and outbound calls (`RestClient`, `RestTemplate`), joined into one trace across services.
- Does nothing until configured, never slows or breaks the caller: events go through a bounded queue and are dropped, not blocked, if the collector is slow or down.
- Masks passwords, tokens, card numbers and the like in headers, query strings and JSON bodies; add your own field names. Bodies can be switched off entirely (`serviceflow.capture-bodies=false`).
- Spring Boot is not pinned or pulled in: the starter uses the version your application already has. IDE completion for every setting.

**Two ways to run it**
- **Collector:** one shared server (Docker, PostgreSQL) that all your services report to, with Prometheus metrics and a Grafana dashboard.
- **Embedded, no collector:** `serviceflow.embedded.enabled=true` serves the map inside your own service at `/serviceflow/`, behind a read key. Storage is `memory`, the application's own database (`app`), or a separate one (`custom`). Supports **PostgreSQL, MySQL/MariaDB, Oracle, SQLite** and H2; creates a single table, `sf_events`, and deletes old events after a retention period.

**Security**
- The read key is required (16+ characters, no placeholders), compared in constant time, and wrong guesses are limited per client address.
- The embedded page is served before your application's own security filters and needs only its own key; it carries a strict Content-Security-Policy and is off by default.
- Logs never contain driver or database messages (they can hold passwords or row data).

## Quick start (embedded)

Gradle:

```groovy
repositories { maven { url 'https://jitpack.io' } }
dependencies { implementation 'com.github.Blood2Code:serviceflow:v0.2.6' }
```

Maven:

```xml
<repositories><repository><id>jitpack.io</id><url>https://jitpack.io</url></repository></repositories>
<dependency>
  <groupId>com.github.Blood2Code</groupId>
  <artifactId>serviceflow</artifactId>
  <version>v0.2.6</version>
</dependency>
```

```properties
spring.application.name=orders
serviceflow.embedded.enabled=true
serviceflow.embedded.read-key=<output of: openssl rand -hex 24>
serviceflow.embedded.storage=memory      # memory | app | custom
```

Open `http://HOST:PORT/serviceflow/` and enter the key. To see several services on one map, run the collector instead and set `serviceflow.collector-url`; see the docs.

## Requirements and limits

Java 17+, Spring Boot 3.x or 4.x, Spring MVC (servlet). Not supported yet: WebFlux, `WebClient`, OpenFeign, Spring Boot 2. PostgreSQL, MySQL and SQLite are tested on real servers; Oracle is written for and checked only against H2's Oracle mode, so try it on a test schema first.

## License

Apache License 2.0
