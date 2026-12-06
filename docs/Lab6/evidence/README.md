# Lab 06 — Evidence index

All evidence is generated on the target machine and must be pasted here (or referenced from the
timestamped raw logs). Do not invent values.

| File | Produced by | What it proves |
|---|---|---|
| `part-a-selfhealing.md` | `scripts/evidence-selfhealing.sh` | deleting a live Pod → Deployment restores 2 Ready replicas |
| `part-a-scaling.md` | `scripts/evidence-scaling.sh` | desired replicas 2→4→2 → cluster reaches the requested count |
| `part-b-failover.md` | `scripts/failover-watch.sh` + fault injection | warm spare takes over with timestamps + availability |
| `raw/*.log` | the scripts above | timestamped command output |

## Capture order

```bash
# 0) one-time
./scripts/apply-minikube.sh
BASE=http://$(minikube ip):30080 ./scripts/create-test-user.sh

# 1) Part A
./scripts/evidence-selfhealing.sh
./scripts/evidence-scaling.sh

# 2) Part B (two terminals)
#    A: watcher
./scripts/failover-watch.sh
#    B: inject the fault
kubectl -n serviya scale deployment gateway-active --replicas=0
#    restore
./scripts/failback.sh
```

Fill the tables in the three markdown files from the raw logs. The final PDF should include the
relevant excerpts and screenshots/recordings.
