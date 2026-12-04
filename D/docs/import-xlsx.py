# 把 团播主账号管理 xlsx 导入到运行中的系统（通过 HTTP API，使用现有账号密码）
import json
import urllib.request
import urllib.error
import openpyxl

BASE = 'http://127.0.0.1:19180'
XLSX = r'C:\path\to\团播主账号管理.xlsx'  # 改成你的 Excel 路径

STATUS_MAP = {
    '新号': 'new', '正在使用': 'using', '待注册': 'wait_reg', '待实名': 'wait_real',
    '待注销': 'wait_del', '已注销': 'deleted', '封号': 'banned', '其他': 'other',
}
FIELDS = ['cardNo', 'ownerName', 'source', 'location', 'realName', 'douyinName',
          'uid', 'douyinId', 'guild', 'team', 'host', 'remark']


def req(method, path, body=None, token=None):
    data = json.dumps(body).encode('utf-8') if body is not None else None
    r = urllib.request.Request(BASE + path, data=data, method=method)
    r.add_header('Content-Type', 'application/json; charset=utf-8')
    if token:
        r.add_header('Authorization', 'Bearer ' + token)
    try:
        with urllib.request.urlopen(r, timeout=20) as resp:
            return json.loads(resp.read().decode('utf-8'))
    except urllib.error.HTTPError as e:
        try:
            return json.loads(e.read().decode('utf-8'))
        except Exception:
            return {'code': e.code, 'msg': str(e)}


def text(v):
    if v is None:
        return ''
    if isinstance(v, float) and v.is_integer():
        return str(int(v))
    return str(v).strip()


def main():
    login = req('POST', '/api/auth/login', {'username': 'admin', 'password': '你的密码'})
    assert login.get('code') == 0, login
    token = login['data']['token']

    ws = openpyxl.load_workbook(XLSX, data_only=True).active
    rows = list(ws.iter_rows(values_only=True))
    head = [text(h) for h in rows[0]]
    idx = {h: i for i, h in enumerate(head)}
    created, skipped = [], []

    for r in rows[1:]:
        if not any(text(c) for c in r):
            continue
        def get(name):
            if name == '号卡实名人':
                for alias in ('号卡实名人', '机主姓名'):
                    if alias in idx and idx[alias] < len(r):
                        return text(r[idx[alias]])
                return ''
            return text(r[idx[name]]) if name in idx and idx[name] < len(r) else ''
        status_label = get('账号状态')
        status = STATUS_MAP.get(status_label)
        if not status:
            skipped.append((get('手机卡号'), '未知状态: ' + status_label))
            continue
        team = get('所属团队')
        if team == '未分团':
            team = ''
        body = {
            'cardNo': get('手机卡号'),
            'ownerName': get('号卡实名人'),
            'source': get('来源'),
            'location': get('位置'),
            'realName': get('抖音实名'),
            'douyinName': get('抖音名'),
            'uid': get('UID'),
            'douyinId': get('抖音号'),
            'guild': get('公会'),
            'status': status,
            'team': team,
            'host': get('账号主持'),
            'remark': get('备注'),
        }
        if not body['cardNo']:
            skipped.append(('', '缺少手机卡号'))
            continue
        res = req('POST', '/api/accounts', body, token)
        if res.get('code') == 0:
            created.append(body['cardNo'])
        else:
            skipped.append((body['cardNo'], res.get('msg')))

    print('导入成功:', len(created))
    print('跳过:', len(skipped))
    for s in skipped:
        print('  -', s)
    total = req('GET', '/api/accounts?pageSize=1', None, token)
    print('系统当前账号总数:', total['data']['total'])


if __name__ == '__main__':
    main()
