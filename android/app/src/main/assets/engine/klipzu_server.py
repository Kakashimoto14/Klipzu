"""Klipzu warm engine: keeps yt-dlp loaded so a lookup doesn't pay Python's start-up every time.

Started once by the app (python klipzu_server.py <yt-dlp zipapp or dir>). It imports yt-dlp and the
extractors people use most, then waits for jobs on stdin, one JSON object per line:

    {"id": "...", "args": ["--dump-single-json", "https://..."], "out": "/path/out.txt", "err": "/path/err.txt"}

Each job runs in a forked child, so it behaves exactly like a fresh `yt-dlp ...` command (own
options, plugins, cookies, exit code) but starts in milliseconds. Replies on stdout, one per line:

    {"id": "...", "pid": 1234}        the job started (the app kills this pid to cancel)
    {"id": "...", "code": 0}          the job finished with this exit code
"""
import io
import json
import os
import sys
import threading
import traceback

if len(sys.argv) > 1 and sys.argv[1]:
    sys.path.insert(0, sys.argv[1])

import yt_dlp  # noqa: E402

# Pay the import cost now, not on each lookup.
for _name in ('tiktok', 'youtube', 'instagram', 'facebook', 'twitter', 'generic', 'common', 'soundcloud',
              'reddit', 'vimeo', 'dailymotion', 'pinterest', 'bilibili', 'twitch'):
    try:
        __import__(f'yt_dlp.extractor.{_name}')
    except Exception:
        pass
for _name in ('yt_dlp.YoutubeDL', 'yt_dlp.postprocessor', 'yt_dlp.downloader', 'yt_dlp.networking',
              'yt_dlp.extractor.extractors', 'ssl', 'http.cookiejar', 'xml.etree.ElementTree', 'hashlib', 'zlib'):
    try:
        __import__(_name)
    except Exception:
        pass
# Finding the extractor for a link compiles ~1,900 URL patterns (most of a lookup's CPU time).
# Compile them once here; every job inherits them.
try:
    from yt_dlp.extractor import gen_extractor_classes
    for _ie in gen_extractor_classes():
        try:
            _ie.suitable('https://klipzu.invalid/')
        except Exception:
            pass
except Exception:
    pass
try:
    import ssl as _ssl
    _ssl.create_default_context()
except Exception:
    pass

_lock = threading.Lock()
_out = sys.stdout


def _reply(obj):
    with _lock:
        _out.write(json.dumps(obj) + '\n')
        _out.flush()


def _child(job):
    code = 1
    try:
        try:
            os.setpgid(0, 0)  # own process group: cancelling also stops aria2c / ffmpeg
        except OSError:
            pass
        devnull = os.open(os.devnull, os.O_RDONLY)
        os.dup2(devnull, 0)
        for fd, path in ((1, job['out']), (2, job['err'])):
            f = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
            os.dup2(f, fd)
            os.close(f)
        # Fresh stream objects: a parent thread may have held the old ones' locks at fork time.
        sys.stdout = io.TextIOWrapper(io.FileIO(1, 'w', closefd=False), encoding='utf-8', errors='replace', line_buffering=True)
        sys.stderr = io.TextIOWrapper(io.FileIO(2, 'w', closefd=False), encoding='utf-8', errors='replace', line_buffering=True)
        sys.stdin = io.TextIOWrapper(io.FileIO(0, 'r', closefd=False), encoding='utf-8')
        if job.get('cwd'):
            os.chdir(job['cwd'])
        sys.argv = ['yt-dlp', *job['args']]
        try:
            yt_dlp.main(job['args'])
            code = 0
        except SystemExit as e:
            code = e.code if isinstance(e.code, int) else (0 if e.code is None else 1)
        except BaseException:
            traceback.print_exc()
            code = 1
        try:
            sys.stdout.flush()
            sys.stderr.flush()
        except Exception:
            pass
    finally:
        os._exit(code)


def _wait(pid, job_id):
    try:
        _, status = os.waitpid(pid, 0)
        code = os.waitstatus_to_exitcode(status)
    except Exception:
        code = -1
    _reply({'id': job_id, 'code': code})


def main():
    _reply({'ready': True, 'version': yt_dlp.version.__version__})
    for line in sys.stdin:
        line = line.strip()
        if not line:
            continue
        try:
            job = json.loads(line)
        except ValueError:
            continue
        if job.get('ping'):
            _reply({'pong': True})
            continue
        with _lock:  # no thread is mid-write while we fork
            _out.flush()
            sys.stderr.flush()
            pid = os.fork()
        if pid == 0:
            _child(job)
        _reply({'id': job['id'], 'pid': pid})
        threading.Thread(target=_wait, args=(pid, job['id']), daemon=True).start()


if __name__ == '__main__':
    main()
