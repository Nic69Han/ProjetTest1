#!/bin/sh
# usage: ./chk.sh landscape|shorts  -> concise check summary (telemetry off)
cd "$(dirname "$0")/$1" && HYPERFRAMES_NO_TELEMETRY=1 DO_NOT_TRACK=1 HYPERFRAMES_NO_UPDATE_CHECK=1 npx hyperframes@0.9.42 check --json 2>/dev/null | python3 -c "
import sys,json
d=sys.stdin.read(); j=json.loads(d[d.find('{'):])
print('ok',j.get('ok'))
def walk(o,pre=''):
    if isinstance(o,dict):
        if 'code' in o and 'severity' in o: print(o['severity'],o['code'],(o.get('selector') or ''),o.get('time'),o['message'][:160])
        for v in o.values(): walk(v)
    elif isinstance(o,list):
        for v in o: walk(v)
walk(j)"
