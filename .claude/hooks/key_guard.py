"""Stops a git add, commit or push that would put a signing key or password in this public repository.

Claude Code runs this before each shell command. Exit code 2 blocks the command and shows the reason.
It is a safety net for Claude sessions only: .gitignore is the first line of defence.
"""
import json
import os
import re
import subprocess
import sys

SECRET_NAME = re.compile(
    r"(\.(jks|keystore|p12|pfx|pem)|(^|/)(keystore|key)\.properties|(^|/)\.env(\.[\w-]+)?|signing-secrets[^/]*)$", re.I)
SECRET_TEXT = re.compile(
    r"^\+.*(-----BEGIN [A-Z ]*PRIVATE KEY-----|RAAH_KEYSTORE_(PASSWORD|BASE64)\s*[=:]\s*[\"']?[A-Za-z0-9+/]{8,})", re.M)
GIT_WRITE = re.compile(r"\bgit\b[^;&|\n]*\s(add|commit|push)\b")


def git(*args):
    done = subprocess.run(["git", *args], capture_output=True, text=True, errors="replace")
    return done.stdout if done.returncode == 0 else ""


def main():
    event = json.load(sys.stdin)
    command = event.get("tool_input", {}).get("command", "")
    if not GIT_WRITE.search(command):
        return 0
    os.chdir(os.environ.get("CLAUDE_PROJECT_DIR") or event.get("cwd") or ".")

    # Files git would pick up now, files in commits not pushed yet, and names typed in a "git add".
    names = set(git("ls-files", "-z", "--cached", "--others", "--exclude-standard").split("\0"))
    names |= set(git("log", "--format=", "--name-only", "-z", "--diff-filter=AM", "HEAD", "--not", "--remotes").split("\0"))
    for part in GIT_WRITE.finditer(command):
        if part.group(1) == "add":
            names |= {w.strip("\"'") for w in re.split(r"[;&|\n]", command[part.end():])[0].split()}
    found = sorted(n.strip() for n in names if SECRET_NAME.search(n.strip()))

    changes = git("diff", "HEAD") + git("log", "-p", "--format=", "HEAD", "--not", "--remotes")
    if SECRET_TEXT.search(changes):
        found.append("a private key or keystore password inside a changed file")
    if not found:
        return 0
    print("Blocked: this repository is public and the change includes " + ", ".join(found) + ". "
          "Move it out of the repository. If it is already in a commit that was not pushed, remove it from that commit. "
          "The key belongs only in GitHub Actions secrets. Do not work around this check; tell Moiz.", file=sys.stderr)
    return 2


sys.exit(main())
