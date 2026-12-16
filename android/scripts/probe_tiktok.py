"""Temporary: looks for where TikTok's public web pages keep live photo clips."""
import re
import yt_dlp

vid, user = '7676420047191018760', 'lianjane_09'
ydl = yt_dlp.YoutubeDL({'quiet': True})
UA_WEB = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36'
UA_MOB = 'Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36'


def get(url, ua):
    try:
        r = ydl.urlopen(yt_dlp.networking.Request(url, headers={'User-Agent': ua, 'Referer': 'https://www.tiktok.com/'}))
        return r.status, r.read().decode('utf-8', 'replace')
    except Exception as e:
        return 'ERR', str(e)[:300]


for name, url, ua in [
    ('web page', f'https://www.tiktok.com/@{user}/photo/{vid}', UA_WEB),
    ('mobile page', f'https://www.tiktok.com/@{user}/photo/{vid}', UA_MOB),
    ('embed', f'https://www.tiktok.com/embed/v2/{vid}', UA_WEB),
    ('oembed', f'https://www.tiktok.com/oembed?url=https://www.tiktok.com/@{user}/photo/{vid}', UA_WEB),
]:
    st, body = get(url, ua)
    print(f'== {name}: status {st}, {len(body)} chars')
    for pat in (r'live[_ ]?photo', r'video_mp4', r'video/tos', r'\.mp4', r'motion', r'"clip'):
        for m in list(re.finditer(pat, body, re.I))[:3]:
            print(f'  [{pat}] ...{body[max(0, m.start() - 200):m.start() + 300]!r}')
