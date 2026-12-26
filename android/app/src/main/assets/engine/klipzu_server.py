"""Klipzu warm engine: keeps yt-dlp loaded so a lookup doesn't pay Python's start-up every time.

Started once by the app (python klipzu_server.py <yt-dlp zipapp or dir>). It imports yt-dlp and the
extractors people use most, then waits for jobs on stdin, one JSON object per line:

    {"id": "...", "args": ["--dump-single-json", "https://..."], "out": "/path/out.txt", "err": "/path/err.txt"}

Each job runs in a forked child, so it behaves exactly like a fresh `yt-dlp ...` command (own
options, plugins, cookies, exit code) but starts in milliseconds. Replies on stdout, one per line:

    {"id": "...", "pid": 1234}        the job started (the app kills this pid to cancel)
    {"id": "...", "code": 0}          the job finished with this exit code

The parent loop is 100% single-threaded (selectors + SIGCHLD wakeup pipe), so os.fork() is always
deadlock-free.
"""
import io
import json
import os
import selectors
import signal
import sys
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

_out = sys.stdout


def _reply(obj):
    _out.write(json.dumps(obj) + '\n')
    _out.flush()


def _exit_code(status):
    if hasattr(os, 'waitstatus_to_exitcode'):
        return os.waitstatus_to_exitcode(status)
    if os.WIFEXITED(status):
        return os.WEXITSTATUS(status)
    if os.WIFSIGNALED(status):
        return -os.WTERMSIG(status)
    return -1


def _child(job, wakeup_fds):
    code = 1
    try:
        try:
            signal.set_wakeup_fd(-1)
        except Exception:
            pass
        try:
            signal.signal(signal.SIGCHLD, signal.SIG_DFL)
        except Exception:
            pass
        for fd in wakeup_fds:
            try:
                os.close(fd)
            except OSError:
                pass
        try:
            os.setpgid(0, 0)  # own process group: cancelling also stops aria2c / ffmpeg
        except OSError:
            pass
        devnull = os.open(os.devnull, os.O_RDONLY)
        os.dup2(devnull, 0)
        if devnull > 2:
            os.close(devnull)
        for fd, path in ((1, job['out']), (2, job['err'])):
            f = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
            os.dup2(f, fd)
            if f > 2:
                os.close(f)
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


def _reap(children):
    while True:
        try:
            pid, status = os.waitpid(-1, os.WNOHANG)
        except ChildProcessError:
            break
        if pid <= 0:
            break
        job_id = children.pop(pid, None)
        if job_id is not None:
            _reply({'id': job_id, 'code': _exit_code(status)})


def _drain_pipe(r_fd):
    while True:
        try:
            chunk = os.read(r_fd, 4096)
            if not chunk:
                break
        except BlockingIOError:
            break


def main():
    r_fd, w_fd = os.pipe()
    os.set_blocking(r_fd, False)
    os.set_blocking(w_fd, False)
    signal.signal(signal.SIGCHLD, lambda _sig, _frame: None)
    signal.set_wakeup_fd(w_fd, warn_on_full_buffer=False)

    stdin_fd = sys.stdin.fileno()
    os.set_blocking(stdin_fd, False)

    sel = selectors.DefaultSelector()
    sel.register(stdin_fd, selectors.EVENT_READ, 'stdin')
    sel.register(r_fd, selectors.EVENT_READ, 'sigchld')

    children = {}
    buf = bytearray()
    eof = False

    _reply({'ready': True, 'version': yt_dlp.version.__version__})

    try:
        while not eof or children:
            try:
                events = sel.select(timeout=1.0)
            except InterruptedError:
                _reap(children)
                continue

            for key, _ in events:
                if key.data == 'sigchld':
                    _drain_pipe(r_fd)
                    _reap(children)
                elif key.data == 'stdin':
                    while True:
                        try:
                            chunk = os.read(stdin_fd, 65536)
                        except BlockingIOError:
                            break
                        if not chunk:
                            eof = True
                            try:
                                sel.unregister(stdin_fd)
                            except Exception:
                                pass
                            break
                        buf.extend(chunk)

                    while True:
                        nl = buf.find(b'\n')
                        if nl < 0:
                            break
                        raw = bytes(buf[:nl]).strip()
                        del buf[:nl + 1]
                        if not raw:
                            continue
                        try:
                            job = json.loads(raw.decode('utf-8', errors='replace'))
                        except ValueError:
                            continue
                        if job.get('ping'):
                            _reply({'pong': True})
                            continue
                        _out.flush()
                        sys.stderr.flush()
                        try:
                            pid = os.fork()
                        except OSError:
                            _reply({'id': job['id'], 'code': -1})
                            continue
                        if pid == 0:
                            sel.close()
                            _child(job, (r_fd, w_fd))
                        children[pid] = job['id']
                        _reply({'id': job['id'], 'pid': pid})

            _reap(children)
    finally:
        sel.close()
        try:
            signal.set_wakeup_fd(-1)
        except Exception:
            pass
        for fd in (r_fd, w_fd):
            try:
                os.close(fd)
            except OSError:
                pass


if __name__ == '__main__':
    main()
