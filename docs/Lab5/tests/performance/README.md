# Lab 05 — JMeter plan

`lb-flow.jmx` is a headless-friendly plan for the Load Balancer study.

## What it does

1. **setUp Thread Group (1 thread, 1 loop)** logs in with the real project endpoint
   `POST /api/v1/auth/login` and extracts `$.token`.
2. A Groovy post-processor publishes the token as the JMeter property `token`.
3. **Load Thread Group** sends `GET /api/v1/notifications?page=0&size=20` with
   `Authorization: Bearer ${__P(token)}`.
4. A Response Assertion requires HTTP 200, so the error rate is meaningful.
5. Thread count, ramp-up and duration are properties: `-Jthreads`, `-Jramp`, `-Jduration`.

## Run

```bash
jmeter -n -t docs/Lab5/tests/performance/lb-flow.jmx \
  -Jthreads=50 -Jramp=10 -Jduration=60 \
  -Jhost=$(minikube ip) -Jport=30080 \
  -Jemail=lab5.user@example.com -Jpassword='Password123!' \
  -l docs/Lab5/evidence/raw/before-50.jtl
```

Repeat for `threads = 1, 50, 200, 500` and for `before` / `after` (replica count 1 vs 3).

## Notes

- The password contains `!`; quote it in the shell.
- The access token TTL is 15 min; a 60 s run is safe. For longer runs, increase `-Jduration`
  carefully or use a refresh step.
- `RATE_LIMIT_ENABLED=false` in the gateway manifest so 429s do not contaminate the Load Balancer
  measurement.
- After the runs: `python3 scripts/plot-results.py`.
