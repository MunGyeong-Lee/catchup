"""Own one disposable PostgreSQL server for the lifetime of the parent JVM pipe."""
import secrets
import subprocess
import sys
import tempfile
from contextlib import contextmanager
from pathlib import Path

BIN = Path("/Library/PostgreSQL/18/bin")


@contextmanager
def disposable_database(password):
    with tempfile.TemporaryDirectory(prefix="catchup-", dir="/tmp") as directory:
        root = Path(directory)
        data = root / "data"
        environment = {"HOME": directory, "LC_ALL": "C", "PATH": "/usr/bin:/bin"}
        port = str(49152 + secrets.randbelow(16384))
        administrator = secrets.token_hex(32)

        def run(program, *arguments, sql=None, credentials=None):
            result = subprocess.run(
                [BIN / program, *arguments], cwd=root, input=sql or "", text=True,
                env=environment | (credentials or {}), stdout=subprocess.PIPE,
                stderr=subprocess.DEVNULL, timeout=90, check=True)
            return result.stdout.strip()

        password_file = root / "bootstrap"
        password_file.write_text(administrator + "\n")
        run("initdb", "-D", data, "-U", "bootstrap", "--pwfile", password_file,
            "--auth=scram-sha-256", "--no-locale", "--encoding=UTF8")
        password_file.write_text(f"*:{port}:*:bootstrap:{administrator}\n")
        password_file.chmod(0o600)
        (data / "pg_hba.conf").write_text(
            "local all bootstrap scram-sha-256\n"
            "host catchup_test verifier 127.0.0.1/32 scram-sha-256\n")
        # No shared socket directory. A failed TCP bind must abort startup as well.
        with (data / "postgresql.conf").open("a") as config:
            config.write(f"""
listen_addresses = '127.0.0.1'
port = {port}
unix_socket_directories = '{directory}'
log_min_error_statement = panic
log_statement = none
""")
        try:
            run("pg_ctl", "-D", data, "-l", root / "server.log", "-w", "start")
            if (data / "postmaster.pid").read_text().splitlines()[5] != "127.0.0.1":
                raise RuntimeError("Private TCP listener unavailable")
            run("psql", "-Xwq", "-v", "ON_ERROR_STOP=1", "-h", directory,
                "-p", port, "-U", "bootstrap", "-d", "postgres",
                credentials={"PGPASSFILE": str(password_file)}, sql=f"""
CREATE DATABASE catchup_test;
REVOKE ALL ON DATABASE postgres, template0, template1, catchup_test FROM PUBLIC;
\\connect catchup_test
REVOKE ALL ON SCHEMA public FROM PUBLIC;
CREATE TABLE public.isolation_marker (value integer);
INSERT INTO public.isolation_marker VALUES (1);
CREATE ROLE verifier LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT
    NOREPLICATION NOBYPASSRLS PASSWORD '{password}';
GRANT CONNECT ON DATABASE catchup_test TO verifier;
CREATE SCHEMA verification;
CREATE SCHEMA guid_repository;
CREATE SCHEMA source_type_schema;
CREATE SCHEMA generation_job;
CREATE SCHEMA legacy_jobs;
GRANT USAGE, CREATE ON SCHEMA verification, guid_repository, source_type_schema,
    generation_job, legacy_jobs TO verifier;
CREATE ROLE marker_reader NOLOGIN;
GRANT USAGE ON SCHEMA public TO marker_reader;
GRANT SELECT ON public.isolation_marker TO marker_reader;
CREATE SCHEMA isolation_audit AUTHORIZATION marker_reader;
SET ROLE marker_reader;
CREATE FUNCTION isolation_audit.marker_intact() RETURNS boolean
    LANGUAGE sql SECURITY DEFINER SET search_path = pg_catalog
    AS 'SELECT count(*) = 1 AND min(value) = 1 FROM public.isolation_marker';
REVOKE ALL ON FUNCTION isolation_audit.marker_intact() FROM PUBLIC;
GRANT USAGE ON SCHEMA isolation_audit TO verifier;
GRANT EXECUTE ON FUNCTION isolation_audit.marker_intact() TO verifier;
RESET ROLE;
ALTER ROLE verifier IN DATABASE catchup_test SET search_path = verification;
ALTER ROLE bootstrap NOLOGIN;
""")
            password_file.unlink()
            yield port, int((data / "postmaster.pid").read_text().splitlines()[0])
        finally:
            if (data / "postmaster.pid").exists():
                run("pg_ctl", "-D", data, "-m", "immediate", "-w", "stop")


if __name__ == "__main__":
    if sys.stdin.buffer.readline() != b"start\n" or sys.stdout.isatty():
        sys.exit(1)
    password = sys.stdin.buffer.readline().strip().decode("ascii")
    if len(password) != 64 or any(character not in "0123456789abcdef" for character in password):
        sys.exit(1)
    with disposable_database(password) as connection:
        print(*connection, flush=True)
        sys.stdin.buffer.read()
