"""Temporary: prints the raw TikTok data for a post (to see how live photos are stored)."""
import json, sys
import yt_dlp
from yt_dlp.extractor.tiktok import TikTokIE

url = sys.argv[1]
ydl = yt_dlp.YoutubeDL({'quiet': False, 'verbose': True})
ie = ydl.get_info_extractor('TikTok')
final = ydl.urlopen(yt_dlp.networking.Request(url, headers={'User-Agent': 'Mozilla/5.0'})).url
print('FINAL', final)
m = TikTokIE._match_valid_url(final.replace('/photo/', '/video/'))
vid, user = m.group('id', 'user_id')
data, status = ie._extract_web_data_and_status(ie._create_url(user, vid), vid)
print('STATUS', status)


def shorten(o, d=0):
    if isinstance(o, dict):
        return {k: shorten(v, d + 1) for k, v in o.items()}
    if isinstance(o, list):
        return [shorten(v, d + 1) for v in o[:3]] + (['...%d more' % (len(o) - 3)] if len(o) > 3 else [])
    if isinstance(o, str) and len(o) > 220:
        return o[:220] + '...'
    return o

print('TOPKEYS', sorted((data or {}).keys()))
print('IMAGEPOST', json.dumps(shorten((data or {}).get('imagePost')), indent=1))
print('VIDEO', json.dumps(shorten((data or {}).get('video')), indent=1))
for k in (data or {}):
    if 'live' in k.lower() or 'photo' in k.lower() or 'image' in k.lower():
        print('KEY', k, json.dumps(shorten(data[k]))[:3000])
try:
    app = ie._extract_aweme_app(vid)
    print('APP formats', [f.get('format_id') for f in app.get('formats', [])])
except Exception as e:
    print('APP failed', e)
try:
    info = ydl.extract_info(final, download=False)
    print('YTDLP formats', [(f.get('format_id'), f.get('vcodec'), f.get('acodec'), f.get('height')) for f in info.get('formats', [])])
except Exception as e:
    print('YTDLP failed', e)
