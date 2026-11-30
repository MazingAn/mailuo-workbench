"""Check the staged source snapshot without printing credential values."""
import json
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent


def git(*args):
    return subprocess.check_output(['git', '-C', str(ROOT), *args])


def local_credentials():
    values = set()
    for relative in ('backend/src/main/resources/application.properties', 'dev/.env.local'):
        file = ROOT / relative
        if not file.exists():
            continue
        for line in file.read_text(encoding='utf-8-sig').splitlines():
            if line.startswith('#') or '=' not in line:
                continue
            key, value = line.split('=', 1)
            if not re.search(r'password|master.key|api.key|report.token', key, re.I):
                continue
            value = value.strip().strip('"\'')
            if len(value) >= 12 and not value.startswith('${'):
                values.add(value)
    return values


def main():
    indexed = [p.split('\t', 1) for p in git('ls-files', '--stage', '-z').decode('utf-8').split('\0') if p]
    paths = [p for _, p in indexed]
    objects = subprocess.Popen(['git', '-C', str(ROOT), 'cat-file', '--batch'], stdin=subprocess.PIPE, stdout=subprocess.PIPE)
    secrets = local_credentials()
    patterns = [re.compile(r'gh[pousr]_[A-Za-z0-9]{25,}'),
                re.compile(r'github_pat_[A-Za-z0-9_]{35,}'),
                re.compile(r'-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----'),
                re.compile(r'\bAKIA[0-9A-Z]{16}\b'),
                re.compile(r'\bsk-[A-Za-z0-9_-]{24,}')]
    problems, total, largest = [], 0, []
    staged = set(paths)
    for entrypoint in ('backend/pom.xml', 'frontend/package.json', 'frontend/src-tauri/Cargo.toml'):
        if entrypoint not in staged:
            problems.append({'path': entrypoint, 'reason': 'required application entry point missing'})
    for source in (ROOT / 'backend' / 'src').rglob('*.java'):
        relative = source.relative_to(ROOT).as_posix()
        if relative not in staged:
            problems.append({'path': relative, 'reason': 'Java source missing from snapshot'})
    for entry, path in indexed:
        parts = Path(path).parts
        suffix = Path(path).suffix
        if (parts[0] in {'src', 'client', 'pom.xml'}
                or (suffix == '.java' and parts[0] != 'backend')
                or (suffix in {'.vue', '.rs'} and parts[0] != 'frontend')):
            problems.append({'path': path, 'reason': 'application source outside frontend or backend'})
        if any(p in {'.git', 'node_modules', 'target', 'dist', '__pycache__'} for p in parts):
            problems.append({'path': path, 'reason': 'cache or nested repository'})
        if path.startswith(('data/', 'runtime/', 'acceptance/', 'dev/tools/')):
            problems.append({'path': path, 'reason': 'local runtime/business evidence'})
        if path.startswith('frontend/design-review/') and '/checks/' not in path:
            problems.append({'path': path, 'reason': 'generated client evidence'})
        if '.env' in Path(path).name and not Path(path).name.endswith('.example'):
            problems.append({'path': path, 'reason': 'environment credentials'})
        if path in {'backend/src/main/resources/application.properties', 'dev/maven/settings.xml'}:
            problems.append({'path': path, 'reason': 'machine configuration'})
        if not path.isascii():
            problems.append({'path': path, 'reason': 'non-ASCII repository path'})
        objects.stdin.write(entry.split()[1].encode('ascii') + b'\n')
        objects.stdin.flush()
        header = objects.stdout.readline().split()
        assert len(header) == 3 and header[1] == b'blob', path
        raw = objects.stdout.read(int(header[2]))
        assert objects.stdout.read(1) == b'\n', path
        total += len(raw)
        if len(raw) > 5 * 1024 * 1024:
            largest.append({'path': path, 'bytes': len(raw)})
        if len(raw) >= 95 * 1024 * 1024:
            problems.append({'path': path, 'reason': 'oversized source file'})
        if b'\0' in raw:
            if not path.startswith(('frontend/public/', 'frontend/src-tauri/icons/')):
                problems.append({'path': path, 'reason': 'unexpected binary in source snapshot'})
            continue
        try:
            text = raw.decode('utf-8-sig')
        except UnicodeDecodeError:
            problems.append({'path': path, 'reason': 'unexpected text encoding'})
            continue
        for index, line in enumerate(text.splitlines(), 1):
            if any(secret in line for secret in secrets) or any(pattern.search(line) for pattern in patterns):
                problems.append({'path': path, 'line': index, 'reason': 'potential credential; value withheld'})
    objects.stdin.close()
    assert objects.wait() == 0
    report = {'files': len(paths), 'bytes': total, 'largeFiles': largest, 'problems': problems,
              'privateConfigExcluded': not any(p in paths for p in ('backend/src/main/resources/application.properties', 'dev/.env.local')),
              'passed': not problems}
    print(json.dumps(report, ensure_ascii=False, indent=2))
    return 0 if report['passed'] else 1


if __name__ == '__main__':
    sys.exit(main())
