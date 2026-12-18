# Working on this repo

Built from the Valxel template for a real-time gateway (Java 21, Spring Boot): live updates from Kafka as Server-Sent Events. README.md explains the design; this file is
what to know before changing it.

## Commands

```bash
./gradlew test                 # unit tests and coverage (build/reports/jacoco)
./gradlew contractTest         # verify consumer pacts in src/test/resources/pacts
./gradlew check                # everything CI runs
```

Run them before you call a change done.

## Where a change goes

| To change | Edit |
| --- | --- |
| Who sees which message | `realtime/Message.java` (`visibleTo`), `realtime/StreamController.java` (`principals`) |
| Delivery, slow clients, limits | `realtime/Subscribers.java`, `realtime/RealtimeProperties.java`, `src/main/resources/application.yaml` |
| Which topics it reads | `app.realtime.topics` (`REALTIME_TOPICS`); `realtime/KafkaFanout.java` |
| Who may open a stream | `access.yaml` (`realtime.subscribe`); security wiring in `config/SecurityConfig.java` |
| The API contract | `api/openapi.yaml`. The stream is the one hand-written mapping (`StreamController`): generated interfaces can't stream |
| What the image is checked against | `conformance.yaml` |

## Conventions

- A message goes only to streams in its tenant whose caller holds one of its readers. Never widen
  `visibleTo` or let a request choose its tenant or principals: they come from the token.
- Streams end when the token expires; clients reconnect and refetch. Messages aren't stored or replayed.
- One slow client never holds up others: it has its own queue and is disconnected when that fills.
- Audit each stream opened (`Auditor`, ids only); the stream is behind `<product>.realtime.stream`.
- No payloads, channel contents or tokens in logs, spans or error reports.

## Don't edit

- `src/test/java/com/valxel/service/probe/`: the test-only endpoint the platform's own tests (security, metrics) call.
- Platform packages (`audit`, `events`, `flags`, `outcomes`, `observability`): change them in the template, not per product, so every service keeps the same contracts.
- `.github/workflows/security.yml` and `.github/scripts/`: managed by the platform.
