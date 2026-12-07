"""Load test for the FastShare backend: full transfer flows in parallel, p50/p95/p99 per stage.

Runs only against an isolated test instance. Tokens are never printed.
Usage: load_test.py BASE_URL [pairs] [transfers] [concurrency]
"""

import asyncio
import hashlib
import os
import statistics
import sys
import time

import httpx

BASE = sys.argv[1].rstrip('/')
PAIRS = int(sys.argv[2]) if len(sys.argv) > 2 else 40
TRANSFERS = int(sys.argv[3]) if len(sys.argv) > 3 else 200
CONC = int(sys.argv[4]) if len(sys.argv) > 4 else 20
PNG = b'\x89PNG\r\n\x1a\n'

lat: dict[str, list[float]] = {}
errors: dict[str, int] = {}


def rec(name: str, t0: float) -> None:
    lat.setdefault(name, []).append((time.perf_counter() - t0) * 1000)


def err(name: str, code: object) -> None:
    key = '%s:%s' % (name, code)
    errors[key] = errors.get(key, 0) + 1


async def req(c: httpx.AsyncClient, name: str, method: str, path: str, ok: int, **kw):
    t0 = time.perf_counter()
    try:
        r = await c.request(method, BASE + path, **kw)
    except httpx.HTTPError as e:
        err(name, type(e).__name__)
        return None
    rec(name, t0)
    if r.status_code != ok:
        err(name, r.status_code)
        return None
    return r


async def register(c, name):
    r = await req(c, 'register', 'POST', '/api/v1/devices/register', 201, json={'name': name})
    return (r.json()['device_id'], {'Authorization': 'Bearer ' + r.json()['token']}) if r else None


async def make_pair(c, i):
    a = await register(c, 'load-a-%d' % i)
    b = await register(c, 'load-b-%d' % i)
    if not a or not b:
        return None
    r = await req(c, 'pairing_code', 'POST', '/api/v1/devices/pairing/code', 201, headers=b[1])
    if not r:
        return None
    r2 = await req(c, 'pairing_claim', 'POST', '/api/v1/devices/pairing/claim', 200, headers=a[1], json={'code': r.json()['code']})
    return (a, b) if r2 else None


async def transfer(c, pair, n):
    (_, ah), (bid, bh) = pair
    data = PNG + os.urandom(64 * 1024 - len(PNG))
    sha = hashlib.sha256(data).hexdigest()
    t0 = time.perf_counter()
    body = {'target_device_id': bid, 'filename': 'load.png', 'mime_type': 'image/png', 'size_bytes': len(data), 'sha256': sha}
    r = await req(c, 'create', 'POST', '/api/v1/transfers', 201, headers={**ah, 'Idempotency-Key': 'load-%d-%s' % (n, sha[:12])}, json=body)
    if not r:
        return False
    tid = r.json()['transfer_id']
    if not await req(c, 'upload', 'PUT', '/api/v1/transfers/%s/content' % tid, 200, headers=ah, content=data):
        return False
    r = await req(c, 'accept', 'POST', '/api/v1/transfers/%s/accept' % tid, 200, headers=bh)
    if not r:
        return False
    r = await req(c, 'download', 'GET', '/api/v1/transfers/%s/content' % tid, 200, headers={**bh, 'X-Download-Grant': r.json()['grant']})
    if not r:
        return False
    if hashlib.sha256(r.content).hexdigest() != sha:
        err('download', 'sha_mismatch')
        return False
    if not await req(c, 'complete', 'POST', '/api/v1/transfers/%s/complete' % tid, 200, headers=bh, json={'sha256': sha}):
        return False
    rec('full_transfer', t0)
    return True


def pct(xs, p):
    xs = sorted(xs)
    return xs[min(len(xs) - 1, max(0, int(round(p / 100 * len(xs) + 0.5)) - 1))]


async def main() -> int:
    limits = httpx.Limits(max_connections=CONC * 2, max_keepalive_connections=CONC * 2)
    async with httpx.AsyncClient(timeout=30, limits=limits) as c:
        pairs = [p for p in await asyncio.gather(*[make_pair(c, i) for i in range(PAIRS)]) if p]
        print('PAIRS_READY %d/%d' % (len(pairs), PAIRS))
        if not pairs:
            return 1
        lat.pop('register', None)
        sem = asyncio.Semaphore(CONC)

        async def one(n):
            async with sem:
                return await transfer(c, pairs[n % len(pairs)], n)

        t0 = time.perf_counter()
        results = await asyncio.gather(*[one(n) for n in range(TRANSFERS)])
        wall = time.perf_counter() - t0
    ok = sum(results)
    print('TRANSFERS ok=%d/%d concurrency=%d wall=%.2fs throughput=%.1f transfers/s' % (ok, TRANSFERS, CONC, wall, ok / wall))
    for name in ('create', 'upload', 'accept', 'download', 'complete', 'full_transfer'):
        xs = lat.get(name, [])
        if xs:
            print('%-14s n=%4d p50=%7.1fms p95=%7.1fms p99=%7.1fms max=%7.1fms mean=%7.1fms' % (
                name, len(xs), pct(xs, 50), pct(xs, 95), pct(xs, 99), max(xs), statistics.mean(xs)))
    print('ERRORS', errors if errors else 0)
    return 0 if ok == TRANSFERS and not errors else 1


if __name__ == '__main__':
    sys.exit(asyncio.run(main()))
