# Pinned reference timezone

`America-Edmonton.tzif` is compiled from the original IANA **2026f** `northamerica`
source. The archive, extracted source, public-domain licence and exact source,
compiler-image and output hashes are retained in this directory. IANA released
[2026f on 27 October 2026](https://www.iana.org/time-zones/releases/2026f).

Alberta's last actual clock jump was 8 March 2026. It remains at UTC-06 after that
jump; November 2026 has no repeated hour. The relevant change is documented in
[IANA 2026c](https://www.iana.org/time-zones/releases/2026c) and
[Alberta's official time guidance](https://www.alberta.ca/albertas-new-time-system-abt).
The IANA file currently abbreviates the resulting zone as `CST`; the app uses the
province's official `ABT` label instead. The UTC offset agrees.

The independent Python oracle loads this file with `ZoneInfo.from_file`, bypassing
the host's timezone database. Its expectations therefore do not inherit the stale
rules that originally existed on the local JDK and Android emulator. The app's
scoped policy is explained in [TIME_POLICY.md](../../docs/TIME_POLICY.md).

To reproduce the reference binary, first make the exact compiler image available:

```sh
docker pull ubuntu@sha256:562111b88caa79c71391c0c4d3c2114a7d5c35915c20561fd893cb1e07929e6b
python scripts/build_timezone.py
python scripts/raw_feed_oracle.py
```

Run these commands from the repository root. The compiler is Ubuntu's `zic 2.39`,
with `-b fat`. Compilation uses no network, a read-only container and an explicitly
scoped temporary output directory. The rebuilt binary must match the retained
SHA-256 before it is accepted. Ordinary checks need neither Docker nor a download.

`clock-oracle.json` contains independent instant/local-offset, service-day epoch,
and local-preview expectations. These include the genuine November 2025 overlap,
the March 2026 gap, and the absence of a November 2026 fallback. The historical
preview policy chooses the earlier offset in overlaps and normalizes gap input
forward; the fixture records the resulting local time as well as its instant.
