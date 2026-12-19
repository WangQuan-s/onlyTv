"""Summarize a tv_timing.py run, optionally collecting live input dimensions.

Run before shutting down the disposable emulator to pair player diagnostics
with the matching frame commits. Never infer resolution from the TV display.
"""
import argparse
import csv
import re
import statistics
from PIL import Image
from tv_timing import ROOT, EVENT, TAG, adb


def video_samples():
    if adb('shell','getprop','ro.kernel.qemu').strip()!=b'1':
        raise RuntimeError('Expected isolated TV emulator')
    log = adb('logcat','-d','-s',TAG+':D')
    latest = {}
    samples = {}
    for line in log.splitlines():
        fields = line.split()
        if len(fields)<6:
            continue
        pid = fields[2]
        video = re.search(rb'video (\d+x\d+) offsetMs (-?\d+) bufferMs',line)
        if video:
            latest[pid] = (video[1].decode(),video[2].decode())
        shown = EVENT.search(line)
        if shown and shown[3]==b'native' and pid in latest:
            samples[(shown[1].decode(),shown[2].decode())] = latest[pid]
    return samples


def report(label, samples):
    folder = ROOT/'build/quality'/label
    stations = [line.split('\t')[0] for line in (ROOT/'app/assets/channels.tsv')
                .read_text(encoding='utf-8').splitlines() if line and not line.startswith('[')]
    with (folder/'timings.tsv').open(encoding='utf-8') as raw:
        print(next(raw).strip())
        rows = list(csv.DictReader(raw,delimiter='\t'))
    if not rows:
        raise ValueError('No measurements')
    grid = Image.new('RGB',(1100,((len(rows)+4)//5)*126))
    unique = {}
    with (folder/'report.tsv').open('w',encoding='utf-8-sig',newline='') as output:
        write = csv.writer(output,delimiter='\t',lineterminator='\n').writerow
        write(['台号','频道','操作','方式','提交画面用时（秒）','截图确认用时（秒）',
               '视频输入尺寸','画面变化比例','初测结果'])
        for i,row in enumerate(rows):
            no = int(row['target'])
            unique.setdefault(no,row)
            size,offset = samples.get((row['shown_ms'],row['target']),('',''))
            key = row['command']
            method = '冷启动' if not i else '下键' if 'DOWN' in key else '上键' if 'UP' in key else '测试选台'
            route = {'native':'直连','web':'网页'}.get(row['player'],'')
            status = {'shown':'出画','no_badge':'截图未确认','timeout':'测试超时',
                      'wrong_channel':'台号不符','error':'测试异常'}[row['status']]
            if row['picture']=='check_static':
                status += '，画面变化小'
            if row['picture']=='black':
                status += '，黑屏待查'
            write([f'{no:02}',stations[no-1],method,route,row['elapsed_s'],
                   row['visible_s'],size,row['changed'],status])
            if no==1 or row['status']!='shown' or row['picture']!='motion' or float(row['visible_s'])>5:
                print(no,method,status,row['elapsed_s'],row['visible_s'],size,offset)
            with Image.open(folder/(row['step']+'.png')) as frame:
                grid.paste(frame.resize((218,123)),(i%5*220,i//5*126))
    grid.save(folder/'checks.jpg',quality=94)
    for kind in ('all','native','web'):
        for field in ('elapsed_s','visible_s'):
            times = [float(s[field]) for s in unique.values()
                     if s[field] and (kind=='all' or kind==s['player'])]
            if times:
                print(kind,field,'samples',len(times),'within 5s',sum(t<=5 for t in times),
                      'min/median/max',min(times),statistics.median(times),max(times))


if __name__=='__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('label')
    parser.add_argument('--read-emulator-log',action='store_true')
    args = parser.parse_args()
    if not re.fullmatch('[a-zA-Z0-9_-]+',args.label):
        parser.error('Use a folder name under build/quality')
    report(args.label,video_samples() if args.read_emulator_log else {})
