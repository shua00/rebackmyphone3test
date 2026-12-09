# TS-NET-01 Server2 IP provenance / report-ordering repair batch

Status: Candidate implementation in progress; not production-applied.

## Fixed inputs
- Production repository: `shua00/rebackmyphone3`
- Production branch: `feature/lan-p2p-v2-only`
- Pinned production Baseline: `1570d632f6be86a7895ad95b401b49706b90c13e`
- Candidate parent: `30bbcbd45d3bdd8def8a31836f27298982a87f36`
- Candidate branch: `candidate/ts-net-01-server2-ip-provenance-20261209`

## Intended repair constraints
1. HTTP `source_ip` records the TCP peer only. It must not be used as a device IP match or UDP destination.
2. `local_ip` is device-reported metadata and may support explicit device selection/display, but is not proof of an observed UDP endpoint.
3. `udp_source_ip` is usable only with a fresh, server-recorded UDP observation timestamp. Missing, future, expired, or offline observations fail closed.
4. HTTP report rows may remain durably stored for history, but an older report must not replace the live device snapshot.
5. Device timestamp is the primary report ordering field. `uptime_ms` is a same-timestamp tie-breaker. Because no stable boot/instance ID exists in the current protocol, a wall-clock rollback alone cannot prove reboot; older timestamps are rejected conservatively.
6. No protocol, database schema, dependency, Android runtime, or production repository runtime change is included in this batch.

## Candidate implementation changes
- Added a 10-minute TTL for UDP-observed source endpoints and a distinct `udp_source_received_at` in-memory field.
- Excluded HTTP `source_ip` from target-device IP matching and route/display candidate lists.
- Added monotonic report-state publication shared by single and batch report handlers.
- Added differential helper tests: the pinned production Baseline is expected to retain the characterized unsafe behavior; Candidate tests assert the repaired behavior.

## Validation still required
- Real HTTP listener integration: concurrent same-device report completion inversion.
- Real UDP listener integration: observation timestamp refresh and expiry, followed by `/api/control` send-path verification.
- Full Python CI on this Candidate branch.
- Review of all Server2 IP consumers for any remaining routing use of HTTP `source_ip`.
- Production application remains prohibited until Stage 0 exit and explicit authorization.


## Dynamic verification: real HTTP report completion inversion

A new real-service test starts an isolated Server2 subprocess and real TCP HTTP listener. The older report is paused after its database commit; a newer report publishes first; then the older request is released. The final live IP is read back through GET /api/cmd_status.

- The pinned production Baseline is expected to reproduce the stale overwrite (192.168.1.10).
- The Candidate is expected to retain the newer snapshot (192.168.1.20).
- This test does not claim Armbian/systemd field validation and does not yet cover the UDP /api/control send path.


## Ordering gate refinement

The report ordering comparator now uses only the device report timestamp. Generic received_at is deliberately excluded from ordering because UDP chat ingress also updates that field; comparing an HTTP device timestamp to a more recent server receive time could reject a valid report under ordinary clock skew. If the current state has no report timestamp (for example, UDP-only state), the first HTTP report may publish. If a current report timestamp exists and the incoming report omits its device timestamp, the incoming report fails closed.


## Timestamp validity boundary

The live-state comparator now accepts only millisecond device timestamps that pass the same basic validity envelope as save_report: at least 1e12 and no more than 24 hours ahead of server received_at. Seconds-scale or far-future timestamps are not ordering keys. This avoids a malformed timestamp pinning the in-memory snapshot ahead of subsequent valid reports.


## Dynamic verification: real control endpoint consumes UDP route freshness

A new subprocess test starts the real Server2 HTTP listener, seeds a known UDP observation into the isolated in-memory device state, calls POST /api/control with force_report/all, and captures the actual send_udp_broadcast destinations. A fresh observation remains eligible; an 11-minute-old observation marked offline is still selected by the pinned Baseline but excluded by Candidate, while subnet broadcast fallback remains.

This test validates the real HTTP control handler and send-target selection, but it does not claim that a real UDP packet refreshed the observation timestamp; the ingress timestamp assignment is separately covered by source inspection and the listener code path.


## Dynamic verification: real UDP listener ingress timestamp

The control-route suite now also sends a valid authenticated chat.message packet through a real UDP socket into the real Server2 UDP listener. It verifies the source IP becomes visible through GET /api/cmd_status and is selected by POST /api/control while fresh. A test-only barrier then ages the observation to 11 minutes and marks it offline; Baseline continues selecting it, while Candidate excludes it and keeps broadcast fallback. This closes the earlier seeded-state-only limitation for UDP ingress freshness.
