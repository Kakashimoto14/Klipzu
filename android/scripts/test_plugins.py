"""Checks the yt-dlp plugins shipped in the Android app (run in CI: python3 android/scripts/test_plugins.py).

1. yt-dlp finds and loads them with the folder layout the app uses.
2. The secure DNS patch falls back to DNS over HTTPS when a lookup fails, is sinkholed, or is forced.
3. TikTok live photos: the clip is found in an image's data.
4. The warm engine (assets/engine/klipzu_server.py) runs jobs like the yt-dlp command, and fast.
5. YouTube's bot check: Klipzu sees it, and its second way (engine/BotCheck.kt) really asks as more players.
"""
import importlib.util
import json
import os
import shutil
import socket
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
ASSETS = os.path.join(HERE, '..', 'app', 'src', 'main', 'assets', 'plugins')


def test_layout_loads():
    root = tempfile.mkdtemp()
    pkg = os.path.join(root, 'fallback', 'klipzu')  # same as Engine.installPlugins
    shutil.copytree(ASSETS, pkg)
    with open(os.path.join(pkg, 'klipzu_dns.json'), 'w') as f:
        json.dump({'mode': 'fallback'}, f)
    out = subprocess.run(
        [sys.executable, '-m', 'yt_dlp', '-v', '--plugin-dirs', os.path.join(root, 'fallback'), '--simulate', 'about:blank'],
        capture_output=True, text=True,
    )
    log = out.stdout + out.stderr
    assert 'Extractor Plugins: KlipzuTikTokIE' in log, log
    assert 'klipzu/yt_dlp_plugins' in log, log
    assert 'Error while importing' not in log, log


def test_dns_fallbacks():
    tmp = tempfile.mkdtemp()
    real = socket.getaddrinfo
    fake = {'blocked.test': socket.gaierror(-2, 'Name or service not known'), 'sink.test': '0.0.0.0', 'ok.test': '93.184.216.34'}

    def fake_lookup(host, port, family=0, type=0, proto=0, flags=0):
        v = fake.get(host)
        if isinstance(v, Exception):
            raise v
        if v:
            return real(v, port, family, type, proto, flags | socket.AI_NUMERICHOST)
        return real(host, port, family, type, proto, flags)

    socket.getaddrinfo = fake_lookup
    try:
        spec = importlib.util.spec_from_file_location(
            'klipzu_dns', os.path.join(ASSETS, 'yt_dlp_plugins', 'extractor', 'klipzu_dns.py'))
        k = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(k)
        k._CONFIG = os.path.join(tmp, 'cfg.json')
        k._LOG = os.path.join(tmp, 'used.txt')
        k._doh = lambda host, t: ['203.0.113.7'] if t == 'A' else []

        def ip(host, port=443):
            return socket.getaddrinfo(host, port, 0, socket.SOCK_STREAM)[0][4][0]

        assert ip('blocked.test') == '203.0.113.7'
        assert ip('sink.test') == '203.0.113.7'
        assert ip('ok.test') == '93.184.216.34'
        assert ip('1.2.3.4') == '1.2.3.4'
        with open(k._CONFIG, 'w') as f:
            json.dump({'mode': 'always'}, f)
        assert ip('ok.test', 'https') == '203.0.113.7'
        with open(k._CONFIG, 'w') as f:
            json.dump({'mode': 'off'}, f)
        try:
            socket.getaddrinfo('blocked.test', 443)
            raise AssertionError('off mode should not use secure DNS')
        except socket.gaierror:
            pass
    finally:
        socket.getaddrinfo = real


def test_live_photo_motion():
    sys.path.insert(0, os.path.join(ASSETS, 'yt_dlp_plugins', 'extractor'))
    import klipzu_tiktok as t
    still = {'imageWidth': 1080, 'imageHeight': 1440}
    assert t._find_motion(still) is None
    clip = 'https://v16-webapp-prime.tiktok.com/video/tos/alisg/abc/?mime_type=video_mp4'
    assert t._find_motion({'livePhoto': {'video': {'playAddr': clip}}}) == clip
    assert t._find_motion({'video': {'urlList': ['https://v19.tiktokcdn.com/obj/tos-alisg-pve/oQ']}}).endswith('/oQ')
    assert t._find_motion({'cover': {'urlList': ['https://p16.tiktokcdn.com/obj/x~tplv-photomode-image.jpeg']}}) is None


def test_warm_engine():
    import time
    server = os.path.join(HERE, '..', 'app', 'src', 'main', 'assets', 'engine', 'klipzu_server.py')
    root = tempfile.mkdtemp()
    pkg = os.path.join(root, 'off', 'klipzu')
    shutil.copytree(ASSETS, pkg)
    with open(os.path.join(pkg, 'klipzu_dns.json'), 'w') as f:
        json.dump({'mode': 'off'}, f)
    p = subprocess.Popen([sys.executable, server, ''], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)
    try:
        assert json.loads(p.stdout.readline()).get('ready')

        def run(args):
            out, err = os.path.join(root, 'o'), os.path.join(root, 'e')
            t0 = time.time()
            p.stdin.write(json.dumps({'id': 'j', 'args': args, 'out': out, 'err': err}) + '\n')
            p.stdin.flush()
            started = json.loads(p.stdout.readline())
            assert started['pid'] > 0, started
            done = json.loads(p.stdout.readline())
            return done['code'], open(out).read() + open(err).read(), time.time() - t0

        code, log, _ = run(['-v', '--plugin-dirs', os.path.join(root, 'off'), '--simulate', 'about:blank'])
        assert 'Extractor Plugins: KlipzuTikTokIE' in log, log
        code, log, _ = run(['--version'])
        assert code == 0 and log.strip(), log
        times = [run(['--simulate', '--plugin-dirs', os.path.join(root, 'off'), 'about:blank'])[2] for _ in range(3)]
        print('warm engine job times:', [round(x, 2) for x in times])
    finally:
        p.kill()


def test_youtube_bot_check():
    import contextlib
    import io
    import re
    import yt_dlp
    from yt_dlp.extractor.youtube import YoutubeIE

    kotlin = os.path.join(HERE, '..', 'app', 'src', 'main', 'java', 'com', 'klipzu', 'app', 'engine', 'BotCheck.kt')
    with open(kotlin) as f:
        clients = re.search(r'CLIENTS = "([^"]+)"', f.read()).group(1)
    # A stand-in for QuickJS: yt-dlp asks it for its version with --help.
    qjs = os.path.join(tempfile.mkdtemp(), 'libqjs.so')
    with open(qjs, 'w') as f:
        f.write('#!/bin/sh\necho "QuickJS version 2025-04-26"\nexit 1\n')
    os.chmod(qjs, 0o755)

    asked = []

    def refuse(self, client, video_id, *args, **kwargs):
        asked.append(client)
        return {'playabilityStatus': {'status': 'LOGIN_REQUIRED', 'reason': 'Sign in to confirm you\u2019re not a bot'},
                'videoDetails': {'videoId': video_id}}

    def run(*extra):
        asked.clear()
        err = io.StringIO()
        with contextlib.redirect_stderr(err), contextlib.redirect_stdout(io.StringIO()):
            try:
                yt_dlp.main(['--ignore-config', '--no-cache-dir', '--dump-single-json', *extra, 'https://www.youtube.com/watch?v=aqz-KE-bpKQ'])
            except SystemExit as e:
                return e.code, err.getvalue(), list(asked)

    patched = {
        '_extract_player_response': refuse,
        '_download_webpage_with_retries': lambda *a, **k: '',
        '_download_initial_webpage': lambda *a, **k: '',
        '_download_initial_data': lambda *a, **k: {},
        '_extract_player_url': lambda *a, **k: 'https://www.youtube.com/s/player/00000000/player_ias.vflset/en_US/base.js',
    }
    old = {k: getattr(YoutubeIE, k) for k in patched if hasattr(YoutubeIE, k)}
    try:
        for k in old:
            setattr(YoutubeIE, k, patched[k])
        code, err, first = run('--ignore-no-formats-error')
        assert not code and 're not a bot' in err, (code, err)  # only a warning: Engine looks for it there
        code, err, _ = run()
        assert code and 're not a bot' in err, (code, err)
        _, err, second = run('--ignore-no-formats-error', '--js-runtimes', f'quickjs:{qjs}', '--extractor-args', clients)
        assert 'Skipping unsupported client' not in err, err
        assert set(second) > set(first) and 'web_safari' in second, (first, second)
    finally:
        for k, v in old.items():
            setattr(YoutubeIE, k, v)
    print(f'YouTube: asked as {first}, then as {second}')


if __name__ == '__main__':
    test_layout_loads()
    test_dns_fallbacks()
    test_live_photo_motion()
    test_warm_engine()
    test_youtube_bot_check()
    print('plugins OK')
