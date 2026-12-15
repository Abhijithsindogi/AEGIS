"""Run migrations and HTTP contract tests against a disposable local PostgreSQL/PostGIS cluster."""
import argparse
import json
import os
from pathlib import Path
import secrets
import shutil
import subprocess
import sys
import tempfile
import time
import urllib.request


def run(args):
    root = Path(__file__).resolve().parent
    jar = root / "target" / "field-service-0.1.0.jar"
    if not jar.exists():
        raise RuntimeError("Build backend with mvn verify first")
    env = os.environ.copy()
    env["PATH"] = str(args.pg_bin) + os.pathsep + env["PATH"]
    env.update(DATABASE_USER="contract", DATABASE_PASSWORD=secrets.token_hex(24),
               DATABASE_URL="jdbc:postgresql://127.0.0.1:18432/postgres", SERVER_PORT="18081",
               SERVER_ADDRESS="127.0.0.1", AEGIS_TEST_PORT="18081",OPERATOR_TOKEN=secrets.token_hex(32))
    ctl = str(args.pg_bin / ("pg_ctl.exe" if os.name == "nt" else "pg_ctl"))
    init = str(args.pg_bin / ("initdb.exe" if os.name == "nt" else "initdb"))
    with tempfile.TemporaryDirectory(prefix="aegis-contract-",dir=args.temp) as temp:
        path = Path(temp)
        password = path / "password"
        password.write_text(env["DATABASE_PASSWORD"], encoding="ascii")
        database = str(path / "db")
        subprocess.run([init, "-D", database, "-U", "contract", "--encoding=UTF8", "--locale=C",
                        "-A", "scram-sha-256", "--pwfile", str(password)], env=env, check=True)
        password.unlink()
        subprocess.run([ctl, "-D", database, "-l", str(path / "postgres.log"), "-o",
                        "-p 18432 -h 127.0.0.1", "-w", "start"], env=env, check=True)
        try:
            with (path / "spring.log").open("w") as log:
                server = subprocess.Popen([args.java, "-jar", str(jar)], cwd=temp, env=env, stdout=log, stderr=subprocess.STDOUT)
                try:
                    for _ in range(100):
                        if server.poll() is not None:
                            raise RuntimeError("Spring startup failed")
                        try:
                            with urllib.request.urlopen("http://127.0.0.1:18081/actuator/health", timeout=2) as r:
                                if json.load(r)["status"] == "UP":
                                    break
                        except OSError:
                            time.sleep(1)
                    else:
                        raise RuntimeError("Service readiness timeout")
                    with urllib.request.urlopen("http://127.0.0.1:18081/v3/api-docs") as r:
                        spec = json.load(r)
                    assert "/v1/events/{id}" in spec["paths"]
                    subprocess.run([sys.executable,str(root / "test_local_service.py")],env=env,check=True)
                    if args.openapi:
                        args.openapi.write_text(json.dumps(spec,indent=2)+"\n",encoding="utf-8")
                    print("Verified OpenAPI paths:",len(spec["paths"]))
                except Exception:
                    print((path / "spring.log").read_text(errors="replace")[-5000:])
                    raise
                finally:
                    server.terminate()
                    server.wait(timeout=30)
        finally:
            subprocess.run([ctl,"-D",database,"-w","-m","fast","stop"],env=env,check=True)


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--pg-bin", type=Path, required=True)
    cli.add_argument("--java", default=shutil.which("java"))
    cli.add_argument("--temp", type=Path)
    cli.add_argument("--openapi", type=Path)
    run(cli.parse_args())
