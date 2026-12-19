#!/usr/bin/env python3
"""Lado Claude del puente: publica comandos en un issue y espera las respuestas.

Uso:
  bridge.py ping                               # atajo
  bridge.py '{"t":"sys","op":"help"}'          # comando JSON
  bridge.py -i 5 CMD1 CMD2 ...                 # varios seguidos, en el issue 5
  bridge.py --issue-new "Sesión: balanza BLE"  # crea un issue de sesión y muestra su número

Usa `gh api` (ya autenticado en el entorno de Claude).
"""
import argparse
import json
import os
import subprocess
import sys
import time

# Repo del buzón (privado). El código vive aparte en Enzohenr/bridge.
REPO = os.environ.get("BRIDGE_REPO", "Enzohenr/bridge-buzon")


def gh(path, method="GET", data=None):
    cmd = ["gh", "api", path, "-X", method]
    if data is not None:
        cmd += ["--input", "-"]
    r = subprocess.run(cmd, input=json.dumps(data) if data is not None else None,
                       capture_output=True, text=True)
    if r.returncode != 0:
        raise RuntimeError(r.stderr.strip() or r.stdout.strip())
    return json.loads(r.stdout) if r.stdout.strip() else None


def post(issue, cmd):
    c = gh(f"repos/{REPO}/issues/{issue}/comments", "POST", {"body": "CMD " + cmd})
    return c["id"], c["created_at"]


def wait(issue, ids, since, timeout):
    """Espera un 'RESP <id>' por cada id. Devuelve {id: (cuerpo, segundos)}."""
    t0 = time.time()
    got = {}
    while len(got) < len(ids) and time.time() - t0 < timeout:
        time.sleep(1)
        page = 1
        while True:
            batch = gh(f"repos/{REPO}/issues/{issue}/comments?since={since}&per_page=100&page={page}")
            for c in batch:
                first = c["body"].split("\n", 1)[0].strip()
                if first.startswith("RESP "):
                    rid = first[5:].strip()
                    if rid.isdigit() and int(rid) in ids and int(rid) not in got:
                        got[int(rid)] = (c["body"], time.time() - t0)
            if len(batch) < 100:
                break
            page += 1
    return got


def body_json(body):
    try:
        return json.loads(body.split("```json\n", 1)[1].rsplit("\n```", 1)[0])
    except Exception:
        return body


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("cmds", nargs="*")
    ap.add_argument("-i", "--issue", type=int, default=1)
    ap.add_argument("-t", "--timeout", type=float, default=40)
    ap.add_argument("--issue-new", metavar="TITULO")
    a = ap.parse_args()

    if a.issue_new:
        n = gh(f"repos/{REPO}/issues", "POST", {"title": a.issue_new})["number"]
        print(f"issue de sesión creado: #{n}")
        return
    if not a.cmds:
        ap.error("falta el comando")

    ids, since = [], None
    for c in a.cmds:
        cid, created = post(a.issue, c)
        since = since or created
        ids.append(cid)
        print(f"→ {cid}: {c}", flush=True)
    got = wait(a.issue, ids, since, a.timeout)
    for cid in ids:
        if cid in got:
            body, secs = got[cid]
            print(f"← {cid} ({secs:.1f} s):")
            print(json.dumps(body_json(body), ensure_ascii=False, indent=1))
        else:
            print(f"← {cid}: (sin respuesta en {a.timeout:.0f} s)")
    sys.exit(0 if len(got) == len(ids) else 1)


if __name__ == "__main__":
    main()
