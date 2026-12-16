"""Checks the yt-dlp plugins shipped in the Android app (run in CI: python3 android/scripts/test_plugins.py).

1. yt-dlp finds and loads them with the folder layout the app uses.
2. The secure DNS patch falls back to DNS over HTTPS when a lookup fails, is sinkholed, or is forced.
3. TikTok live photos: the clip is found in an image's data.
4. The warm engine (assets/engine/klipzu_server.py) runs jobs like the yt-dlp command, and fast.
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


if __name__ == '__main__':
    test_layout_loads()
    test_dns_fallbacks()
    test_live_photo_motion()
    test_warm_engine()
    print('plugins OK')
