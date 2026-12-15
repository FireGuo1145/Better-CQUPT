// Android 模拟器专用。仅监听回环地址，所有请求只读本地样例或更新内存状态。
import http from 'node:http';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

const FIXTURES = fileURLToPath(new URL('./fixtures', import.meta.url));

function send(res, status, body, type = 'application/json; charset=utf-8') {
  res.writeHead(status, { 'content-type': type, 'cache-control': 'no-store' });
  res.end(body);
}

async function readBody(req) {
  req.setEncoding('utf8');
  let raw = '';
  for await (const chunk of req) {
    raw += chunk;
    if (raw.length > 64000) throw new Error('请求体过大');
  }
  return raw ? JSON.parse(raw) : {};
}

// Keep the first week with sample courses visible no matter when the demo is run.
async function curriculum(studentNo) {
  const data = JSON.parse(await readFile(join(FIXTURES, 'curriculum.json'), 'utf8'));
  data.student_id = studentNo;
  const day = 86400000;
  const now = new Date(Date.now() + 8 * 3600000);
  const monday = Date.parse(now.toISOString().slice(0, 10)) - ((now.getUTCDay() + 6) % 7) * day;
  const firstWeek = Math.min(...data.instances.map(lesson => lesson.week));
  const date = (week, weekday) => new Date(monday + ((week - firstWeek) * 7 + weekday - 1) * day).toISOString().slice(0, 10);
  data.week_1_monday = date(1, 1);
  for (const lesson of data.instances) lesson.date = date(lesson.week, lesson.day);
  return JSON.stringify(data);
}

const mockFlweb = {
  user: {
    id: 'u_demo_me',
    username: '示例同学',
    email: 'demo@flweb.cn',
    studentNo: '2023000001',
    unifyId: '1234567',
    bound: true,
  },
  todos: [],
  blocked: new Set(),
  friends: [
    { userId: '1', username: '系统提醒', studentNo: '', unifyId: '', since: new Date().toISOString() },
    { userId: 'u_lin', username: '林同学', studentNo: '2023000002', unifyId: '2222222', since: new Date().toISOString() },
  ],
  incoming: [
    {
      id: 'fr_demo_1',
      fromUserId: 'u_zhang',
      fromUsername: '张同学',
      fromStudentNo: '2023000004',
      toUserId: 'u_demo_me',
      note: '高数同班，加个好友一起约自习～',
      status: 'pending',
      createdAt: new Date().toISOString(),
    },
  ],
  outgoing: [],
  peersCatalog: [
    { userId: 'u_lin', username: '林同学', studentNo: '2023000002', unifyId: '2222222' },
    { userId: 'u_chen', username: '陈同学', studentNo: '2023000003', unifyId: '3333333' },
    { userId: 'u_wang', username: '王同学', studentNo: '2023000005', unifyId: '5555555' },
  ],
  nextMsgId: 10,
  messages: [
    { id: 1, fromUserId: '1', toUserId: 'u_demo_me', content: '欢迎使用 Better CQUPT！这里会接收官方系统通知。', createdAt: Date.now() - 3600_000 },
    { id: 2, fromUserId: 'u_lin', toUserId: 'u_demo_me', content: '下午没课一起去老图吗？', createdAt: Date.now() - 1800_000 },
    { id: 3, fromUserId: 'u_chen', toUserId: 'u_demo_me', content: '同学你好，看你这节也没课，约着打羽毛球吗？', createdAt: Date.now() - 600_000 },
  ],
};

async function serveFlwebMock(req, res, route, searchParams) {
  const body = req.method === 'POST' || req.method === 'PUT' ? await readBody(req) : {};

  if (route === '/api/auth/oidc/login') {
    const link = 'bettercqupt://auth/callback?ticket=mock-ticket';
    return send(res, 200, `<meta name="viewport" content="width=device-width"><a href="${link}">以示例账号返回 Better CQUPT</a>`, 'text/html; charset=utf-8');
  }
  if (route === '/api/auth/exchange') {
    if (body.ticket !== 'mock-ticket' && body.ticket !== 'mock-unbound') {
      return send(res, 401, JSON.stringify({ error: '无效的模拟授权码' }));
    }
    mockFlweb.user.bound = body.ticket === 'mock-ticket';
    return send(res, 200, JSON.stringify({ token: 'mock-flweb-token', user: mockFlweb.user }));
  }
  if (route === '/api/auth/logout') {
    return send(res, 200, JSON.stringify({ ok: true }));
  }
  if (route === '/api/user/me') {
    return send(res, 200, JSON.stringify({ user: mockFlweb.user }));
  }
  if (route === '/api/user/bind') {
    mockFlweb.user.studentNo = String(body.studentNo || mockFlweb.user.studentNo);
    mockFlweb.user.unifyId = String(body.unifyId || mockFlweb.user.unifyId);
    mockFlweb.user.bound = true;
    return send(res, 200, JSON.stringify({ user: mockFlweb.user }));
  }
  if (route === '/api/user/profile') {
    const name = String(body.username || '').trim();
    if (!name) return send(res, 400, JSON.stringify({ error: '用户名不能为空' }));
    mockFlweb.user.username = name;
    return send(res, 200, JSON.stringify({ user: mockFlweb.user }));
  }
  if (route === '/api/curriculum') {
    return send(res, 200, await curriculum(mockFlweb.user.studentNo));
  }
  if (route === '/api/todos' && req.method === 'GET') {
    return send(res, 200, JSON.stringify({ todos: mockFlweb.todos }));
  }
  if (route === '/api/todos' && req.method === 'POST') {
    const todo = { ...body, id: `todo_mock_${Date.now()}`, createdAt: new Date().toISOString() };
    mockFlweb.todos.push(todo);
    return send(res, 201, JSON.stringify({ todo }));
  }
  if (route.startsWith('/api/todos/') && req.method === 'DELETE') {
    const id = decodeURIComponent(route.slice('/api/todos/'.length));
    mockFlweb.todos = mockFlweb.todos.filter((t) => t.id !== id);
    return send(res, 200, JSON.stringify({ ok: true }));
  }
  if (route === '/api/friends' && req.method === 'GET') {
    const friendSet = new Set(mockFlweb.friends.map((f) => f.userId));
    const withLast = (item) => {
      const pairMsgs = mockFlweb.messages.filter(
        (m) => (m.fromUserId === mockFlweb.user.id && m.toUserId === item.userId) || (m.fromUserId === item.userId && m.toUserId === mockFlweb.user.id),
      );
      const last = pairMsgs[pairMsgs.length - 1];
      return { ...item, lastMessage: last?.content || '', lastMessageAt: last?.createdAt || 0 };
    };
    const friends = mockFlweb.friends.filter((f) => !mockFlweb.blocked.has(f.userId)).map(withLast);
    const tempPeerIds = new Set();
    for (const m of mockFlweb.messages) {
      const pid = m.fromUserId === mockFlweb.user.id ? m.toUserId : m.fromUserId;
      if (pid !== mockFlweb.user.id && !friendSet.has(pid) && !mockFlweb.blocked.has(pid)) tempPeerIds.add(pid);
    }
    const tempChats = [...tempPeerIds].map((pid) => {
      const p = mockFlweb.peersCatalog.find((x) => x.userId === pid) || { userId: pid, username: '同学', studentNo: '', unifyId: '' };
      return withLast({ ...p, since: '', isTemp: true });
    });
    const incoming = mockFlweb.incoming.filter((r) => !mockFlweb.blocked.has(r.fromUserId));
    return send(res, 200, JSON.stringify({ friends, tempChats, incoming, outgoing: mockFlweb.outgoing }));
  }
  if (route === '/api/friends/request' && req.method === 'POST') {
    const q = String(body.query || '').trim();
    const toUID = String(body.toUserId || '').trim();
    const peer = mockFlweb.peersCatalog.find((p) => p.userId === toUID || p.studentNo === q || p.unifyId === q)
      || { userId: `u_${q || 'new'}`, username: `同学 ${q.slice(-4) || '新朋友'}`, studentNo: /^\d{10}$/.test(q) ? q : '2023000099' };
    const reqObj = {
      id: `fr_${Date.now()}`,
      fromUserId: mockFlweb.user.id,
      toUserId: peer.userId,
      toUsername: peer.username,
      toStudentNo: peer.studentNo,
      note: String(body.note || ''),
      status: 'pending',
      createdAt: new Date().toISOString(),
    };
    mockFlweb.outgoing.unshift(reqObj);
    return send(res, 201, JSON.stringify({ request: reqObj }));
  }
  if (route.startsWith('/api/friends/requests/') && route.endsWith('/respond') && req.method === 'POST') {
    const id = decodeURIComponent(route.slice('/api/friends/requests/'.length, -'/respond'.length));
    const idx = mockFlweb.incoming.findIndex((r) => r.id === id);
    if (idx === -1) return send(res, 404, JSON.stringify({ error: '申请不存在' }));
    const [reqObj] = mockFlweb.incoming.splice(idx, 1);
    if (body.accept) {
      mockFlweb.friends.push({
        userId: reqObj.fromUserId,
        username: reqObj.fromUsername || '同学',
        studentNo: reqObj.fromStudentNo || '',
        unifyId: '',
        since: new Date().toISOString(),
      });
    }
    return send(res, 200, JSON.stringify({ request: { ...reqObj, status: body.accept ? 'accepted' : 'rejected' } }));
  }
  if (route.startsWith('/api/friends/') && req.method === 'DELETE') {
    const uid = decodeURIComponent(route.slice('/api/friends/'.length));
    if (uid === '1') return send(res, 403, JSON.stringify({ error: '系统提醒为默认联系人，无法删除' }));
    mockFlweb.friends = mockFlweb.friends.filter((f) => f.userId !== uid);
    return send(res, 200, JSON.stringify({ ok: true }));
  }
  if (route === '/api/blocks' && req.method === 'POST') {
    const uid = String(body.userId || '').trim();
    if (uid === '1') return send(res, 403, JSON.stringify({ error: '不能屏蔽系统提醒账号' }));
    mockFlweb.blocked.add(uid);
    mockFlweb.friends = mockFlweb.friends.filter((f) => f.userId !== uid);
    mockFlweb.incoming = mockFlweb.incoming.filter((r) => r.fromUserId !== uid);
    return send(res, 200, JSON.stringify({ ok: true }));
  }
  if (route === '/api/free-peers' && req.method === 'GET') {
    const friendSet = new Set(mockFlweb.friends.map((f) => f.userId));
    const peers = mockFlweb.peersCatalog
      .filter((p) => !mockFlweb.blocked.has(p.userId))
      .map((p) => ({ userId: p.userId, username: p.username, studentNo: p.studentNo, isFriend: friendSet.has(p.userId) }));
    return send(res, 200, JSON.stringify({ peers }));
  }
  if (route === '/api/messages' && req.method === 'GET') {
    const peerId = searchParams.get('peerId') || '';
    const afterId = Number(searchParams.get('afterId') || 0);
    if (mockFlweb.blocked.has(peerId)) return send(res, 403, JSON.stringify({ error: '已屏蔽，无法查看消息' }));
    const isFriend = mockFlweb.friends.some((f) => f.userId === peerId);
    const messages = mockFlweb.messages.filter(
      (m) => m.id > afterId && ((m.fromUserId === mockFlweb.user.id && m.toUserId === peerId) || (m.fromUserId === peerId && m.toUserId === mockFlweb.user.id)),
    );
    return send(res, 200, JSON.stringify({ messages, isFriend }));
  }
  if (route === '/api/messages' && req.method === 'POST') {
    const toUserId = String(body.toUserId || '').trim();
    const content = String(body.content || '').trim();
    if (!content) return send(res, 400, JSON.stringify({ error: '消息内容不能为空' }));
    if ([...content].length > 200) return send(res, 400, JSON.stringify({ error: '单条消息不能超过 200 字' }));
    if (mockFlweb.blocked.has(toUserId)) return send(res, 403, JSON.stringify({ error: '无法发送消息（已屏蔽）' }));
    const isFriend = mockFlweb.friends.some((f) => f.userId === toUserId);
    if (!isFriend) {
      const mySent = mockFlweb.messages.filter((m) => m.fromUserId === mockFlweb.user.id && m.toUserId === toUserId).length;
      const peerReplied = mockFlweb.messages.filter((m) => m.fromUserId === toUserId && m.toUserId === mockFlweb.user.id).length;
      if (peerReplied === 0 && mySent >= 1) {
        return send(res, 403, JSON.stringify({ error: '对方回复前最多只能发送 1 条临时消息' }));
      }
    }
    const msg = { id: ++mockFlweb.nextMsgId, fromUserId: mockFlweb.user.id, toUserId, content, createdAt: Date.now() };
    mockFlweb.messages.push(msg);
    return send(res, 201, JSON.stringify({ message: msg }));
  }
  if (!mockFlweb.groupMessages) {
    mockFlweb.groupMessages = [
      {
        id: 1,
        groupId: 'all',
        fromUserId: 'owner-1706868',
        fromUsername: '群主',
        fromUnifyId: '1706868',
        isOwner: true,
        content: '欢迎来到 Better CQUPT 全员群！',
        createdAt: Date.now() - 1800 * 1000,
      },
    ];
    mockFlweb.nextGroupMsgId = 1;
  }
  if (!mockFlweb.groupState) {
    mockFlweb.groupState = { allMuted: false, admins: new Set() };
  }
  const buildMockGroup = () => {
    const last = mockFlweb.groupMessages[mockFlweb.groupMessages.length - 1];
    const myRole = mockFlweb.user.unifyId === '1706868'
      ? 'owner'
      : mockFlweb.groupState.admins.has(mockFlweb.user.id) ? 'admin' : 'member';
    return {
      id: 'all',
      name: '全员群',
      ownerUnifyId: '1706868',
      ownerUserId: 'owner-1706868',
      ownerUsername: '群主',
      isAllGroup: true,
      canLeave: false,
      allMuted: mockFlweb.groupState.allMuted,
      myRole,
      memberCount: mockFlweb.friends.length + 1,
      lastMessage: last?.content || '',
      lastSender: last?.fromUsername || '',
      lastMessageAt: last?.createdAt || 0,
    };
  };
  if (route === '/api/groups' && req.method === 'GET') {
    return send(res, 200, JSON.stringify({ groups: [buildMockGroup()] }));
  }
  if (route === '/api/groups/all/members' && req.method === 'GET') {
    const g = buildMockGroup();
    const members = [
      { userId: 'owner-1706868', username: '群主', unifyId: '1706868', role: 'owner', joinedAt: '' },
      { userId: mockFlweb.user.id, username: mockFlweb.user.username, unifyId: mockFlweb.user.unifyId, role: g.myRole, joinedAt: '' },
      ...mockFlweb.friends.filter((f) => f.userId !== '1').map((f) => ({
        userId: f.userId, username: f.username, unifyId: f.unifyId,
        role: mockFlweb.groupState.admins.has(f.userId) ? 'admin' : 'member', joinedAt: '',
      })),
    ];
    return send(res, 200, JSON.stringify({ group: g, members }));
  }
  if (route === '/api/groups/all/mute' && req.method === 'POST') {
    mockFlweb.groupState.allMuted = Boolean(body.allMuted);
    return send(res, 200, JSON.stringify({ group: buildMockGroup() }));
  }
  if (route === '/api/groups/all/admins' && req.method === 'POST') {
    const uid = String(body.userId || '');
    if (body.isAdmin) mockFlweb.groupState.admins.add(uid);
    else mockFlweb.groupState.admins.delete(uid);
    return send(res, 200, JSON.stringify({ member: { userId: uid, username: uid, role: body.isAdmin ? 'admin' : 'member', joinedAt: '' } }));
  }
  if (route === '/api/groups/all/leave' && req.method === 'POST') {
    return send(res, 403, JSON.stringify({ error: '该群为默认全员群，不可退出' }));
  }
  if (route === '/api/groups/all/messages' && req.method === 'GET') {
    const afterId = Number(searchParams.get('afterId') || 0);
    const messages = mockFlweb.groupMessages.filter((m) => m.id > afterId);
    const g = buildMockGroup();
    return send(res, 200, JSON.stringify({
      group: g,
      messages,
      myRole: g.myRole,
      isOwner: g.myRole === 'owner',
    }));
  }
  if (route === '/api/groups/all/messages' && req.method === 'POST') {
    const content = String(body.content || '').trim();
    if (!content) return send(res, 400, JSON.stringify({ error: '消息内容不能为空' }));
    if ([...content].length > 200) return send(res, 400, JSON.stringify({ error: '单条消息不能超过 200 字' }));
    const msg = {
      id: ++mockFlweb.nextGroupMsgId,
      groupId: 'all',
      fromUserId: mockFlweb.user.id,
      fromUsername: mockFlweb.user.username,
      fromUnifyId: mockFlweb.user.unifyId,
      isOwner: mockFlweb.user.unifyId === '1706868',
      content,
      createdAt: Date.now(),
    };
    mockFlweb.groupMessages.push(msg);
    return send(res, 201, JSON.stringify({ message: msg }));
  }
  if (route.startsWith('/api/groups/all/messages/') && req.method === 'DELETE') {
    const msgId = Number(route.slice('/api/groups/all/messages/'.length));
    mockFlweb.groupMessages = mockFlweb.groupMessages.filter((m) => m.id !== msgId);
    return send(res, 200, JSON.stringify({ ok: true }));
  }
  return send(res, 404, JSON.stringify({ error: `mock route not found: ${route}` }));
}

const port = Number(process.env.PORT || 18765);
// Keep the demo connection alive while a user fills in a form between requests.
http.createServer({ keepAliveTimeout: 65000, headersTimeout: 70000 }, async (req, res) => {
  try {
    const { pathname, searchParams } = new URL(req.url, 'http://localhost');
    const direct = /^\/api\/curriculum\/(\d{10})\/curriculum\.json$/.exec(pathname);
    if (direct) return send(res, 200, await curriculum(direct[1]));
    if (req.method === 'GET' && pathname === '/new_wxapp/wxUnifyId/login') {
      return send(res, 200, await readFile(join(FIXTURES, 'login.json')));
    }
    await serveFlwebMock(req, res, pathname, searchParams);
  } catch {
    send(res, 500, JSON.stringify({ error: '模拟请求失败，请检查请求和样例数据' }));
  }
}).listen(port, '127.0.0.1', () => console.log(`Better CQUPT mock listening on 127.0.0.1:${port}`));
