require('dotenv').config();

const express = require('express');
const http = require('http');
const cors = require('cors');
const helmet = require('helmet');
const bcrypt = require('bcryptjs');
const jwt = require('jsonwebtoken');
const crypto = require('crypto');
const { Pool } = require('pg');
const { Server } = require('socket.io');
const rateLimit = require('express-rate-limit');

const app = express();
const server = http.createServer(app);
const pool = new Pool({ connectionString: process.env.DATABASE_URL });

const io = new Server(server);

app.use(helmet());
app.use(cors());
app.use(express.json({ limit: '1mb' }));

const limiter = rateLimit({
  windowMs: 15 * 60 * 1000,
  limit: 10
});

function asyncHandler(fn) {
  return (req, res, next) =>
    Promise.resolve(fn(req, res, next)).catch(next);
}

function auth(req, res, next) {
  try {
    const token = (req.headers.authorization || '').replace(/^Bearer /, '');
    req.user = jwt.verify(token, process.env.JWT_SECRET);
    next();
  } catch {
    res.status(401).json({ error: 'Необходимо войти' });
  }
}

function makeToken(user) {
  return jwt.sign(
    { id: user.id, mellId: user.mell_id, role: user.role },
    process.env.JWT_SECRET,
    { expiresIn: '7d' }
  );
}

app.get('/api/status', (req, res) => {
  res.json({
    app: 'MELLCHAT',
    status: 'online',
    version: '1.0.0'
  });
});

// REGISTER
app.post('/api/register', limiter, asyncHandler(async (req, res) => {
  const { username, email, password } = req.body;

  if (
    typeof username !== 'string' ||
    typeof email !== 'string' ||
    typeof password !== 'string'
  ) {
    return res.status(400).json({ error: 'Заполни все поля' });
  }

  const name = username.trim();
  const mail = email.trim().toLowerCase();

  if (name.length < 2 || name.length > 24)
    return res.status(400).json({ error: 'Имя: 2–24 символа' });

  if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(mail))
    return res.status(400).json({ error: 'Неверный email' });

  if (password.length < 8 || Buffer.byteLength(password, 'utf8') > 72)
    return res.status(400).json({ error: 'Пароль: от 8 символов' });

  const hash = await bcrypt.hash(password, 12);

  for (let i = 0; i < 10; i++) {
    const mellId = 'MELL-' + crypto.randomInt(100000, 1000000);

    try {
      const result = await pool.query(
        `INSERT INTO users (mell_id, username, email, password_hash)
         VALUES ($1, $2, $3, $4)
         RETURNING id, mell_id, username, email, role, created_at`,
        [mellId, name, mail, hash]
      );

      const user = result.rows[0];

      return res.status(201).json({
        message: 'Добро пожаловать в MELLCHAT!',
        user,
        token: makeToken(user)
      });
    } catch (error) {
      if (error.code === '23505') {
        if (error.constraint === 'users_email_key')
          return res.status(409).json({ error: 'Email уже занят' });
        continue;
      }
      throw error;
    }
  }

  res.status(500).json({ error: 'Не удалось создать ID' });
}));

// LOGIN
app.post('/api/login', limiter, asyncHandler(async (req, res) => {
  const { email, password } = req.body;

  if (typeof email !== 'string' || typeof password !== 'string')
    return res.status(400).json({ error: 'Укажи email и пароль' });

  const result = await pool.query(
    'SELECT * FROM users WHERE email = $1',
    [email.trim().toLowerCase()]
  );

  const user = result.rows[0];

  if (!user || !(await bcrypt.compare(password, user.password_hash)))
    return res.status(401).json({ error: 'Неверный email или пароль' });

  const { password_hash, ...safeUser } = user;

  res.json({
    message: 'Вход выполнен',
    user: safeUser,
    token: makeToken(user)
  });
}));

// MY PROFILE
app.get('/api/me', auth, asyncHandler(async (req, res) => {
  const result = await pool.query(
    `SELECT id, mell_id, username, email, avatar_url, role, vip_until
     FROM users WHERE id = $1`,
    [req.user.id]
  );

  if (!result.rows[0])
    return res.status(404).json({ error: 'Аккаунт не найден' });

  res.json({ user: result.rows[0] });
}));

// FIND USER
app.get('/api/users/:mellId', auth, asyncHandler(async (req, res) => {
  const result = await pool.query(
    `SELECT mell_id, username, avatar_url
     FROM users WHERE mell_id = $1`,
    [req.params.mellId.toUpperCase()]
  );

  if (!result.rows[0])
    return res.status(404).json({ error: 'Пользователь не найден' });

  res.json({ user: result.rows[0] });
}));

// SEND FRIEND REQUEST
app.post('/api/friends/request', auth, asyncHandler(async (req, res) => {
  const mellId = req.body.mellId;

  if (typeof mellId !== 'string')
    return res.status(400).json({ error: 'Укажи ID друга' });

  const found = await pool.query(
    'SELECT id, mell_id FROM users WHERE mell_id = $1',
    [mellId.trim().toUpperCase()]
  );

  if (!found.rows[0])
    return res.status(404).json({ error: 'Пользователь не найден' });

  if (found.rows[0].id === req.user.id)
    return res.status(400).json({ error: 'Нельзя добавить себя' });

  try {
    const result = await pool.query(
      `INSERT INTO friend_requests (requester_id, recipient_id)
       VALUES ($1, $2) RETURNING id, status, created_at`,
      [req.user.id, found.rows[0].id]
    );

    res.status(201).json({
      message: 'Заявка отправлена',
      request: result.rows[0]
    });
  } catch (error) {
    if (error.code === '23505')
      return res.status(409).json({
        error: 'Заявка уже существует или вы уже друзья'
      });
    throw error;
  }
}));

// INCOMING REQUESTS
app.get('/api/friends/requests', auth, asyncHandler(async (req, res) => {
  const result = await pool.query(
    `SELECT f.id, u.mell_id, u.username, f.created_at
     FROM friend_requests f
     JOIN users u ON u.id = f.requester_id
     WHERE f.recipient_id = $1 AND f.status = 'pending'
     ORDER BY f.created_at DESC`,
    [req.user.id]
  );

  res.json({ requests: result.rows });
}));

// ACCEPT REQUEST
app.post('/api/friends/requests/:id/accept', auth, asyncHandler(async (req, res) => {
  const result = await pool.query(
    `UPDATE friend_requests SET status = 'accepted'
     WHERE id = $1 AND recipient_id = $2 AND status = 'pending'
     RETURNING id`,
    [req.params.id, req.user.id]
  );

  if (!result.rowCount)
    return res.status(404).json({ error: 'Заявка не найдена' });

  res.json({ message: 'Теперь вы друзья!' });
}));

// REJECT REQUEST
app.post('/api/friends/requests/:id/reject', auth, asyncHandler(async (req, res) => {
  const result = await pool.query(
    `UPDATE friend_requests SET status = 'rejected'
     WHERE id = $1 AND recipient_id = $2 AND status = 'pending'
     RETURNING id`,
    [req.params.id, req.user.id]
  );

  if (!result.rowCount)
    return res.status(404).json({ error: 'Заявка не найдена' });

  res.json({ message: 'Заявка отклонена' });
}));

// FRIEND LIST
app.get('/api/friends', auth, asyncHandler(async (req, res) => {
  const result = await pool.query(
    `SELECT u.mell_id, u.username, u.avatar_url
     FROM friend_requests f
     JOIN users u ON u.id = CASE
       WHEN f.requester_id = $1 THEN f.recipient_id
       ELSE f.requester_id END
     WHERE (f.requester_id = $1 OR f.recipient_id = $1)
       AND f.status = 'accepted'
     ORDER BY u.username`,
    [req.user.id]
  );

  res.json({ friends: result.rows });
}));


// PRIVATE CONVERSATIONS

app.post('/api/conversations/:mellId', auth, asyncHandler(async (req, res) => {
  const found = await pool.query(
    'SELECT id, mell_id FROM users WHERE mell_id = $1',
    [req.params.mellId.trim().toUpperCase()]
  );

  if (!found.rowCount)
    return res.status(404).json({ error: 'Пользователь не найден' });

  const friendId = found.rows[0].id;

  if (String(friendId) === String(req.user.id))
    return res.status(400).json({ error: 'Нельзя создать чат с собой' });

  const friendship = await pool.query(
    `SELECT 1 FROM friend_requests
     WHERE status = 'accepted'
     AND (
       (requester_id = $1 AND recipient_id = $2)
       OR (requester_id = $2 AND recipient_id = $1)
     )`,
    [req.user.id, friendId]
  );

  if (!friendship.rowCount)
    return res.status(403).json({ error: 'Сначала добавьте пользователя в друзья' });

  const result = await pool.query(
    `INSERT INTO conversations (user1_id, user2_id)
     VALUES (LEAST($1::bigint, $2::bigint),
             GREATEST($1::bigint, $2::bigint))
     ON CONFLICT (user1_id, user2_id)
     DO UPDATE SET created_at = conversations.created_at
     RETURNING id, created_at`,
    [req.user.id, friendId]
  );

  res.status(201).json({
    message: 'Личный чат готов',
    conversation: result.rows[0],
    friend: found.rows[0]
  });
}));

// MY CONVERSATIONS
app.get('/api/conversations', auth, asyncHandler(async (req, res) => {
  const result = await pool.query(
    `SELECT c.id, c.created_at, u.mell_id, u.username, u.avatar_url,
       latest.content AS last_message,
       latest.created_at AS last_message_at
     FROM conversations c
     JOIN users u ON u.id = CASE
       WHEN c.user1_id = $1 THEN c.user2_id ELSE c.user1_id END
     LEFT JOIN LATERAL (
       SELECT content, created_at FROM messages
       WHERE conversation_id = c.id
       ORDER BY id DESC LIMIT 1
     ) latest ON TRUE
     WHERE c.user1_id = $1 OR c.user2_id = $1
     ORDER BY COALESCE(latest.created_at, c.created_at) DESC`,
    [req.user.id]
  );

  res.json({ conversations: result.rows });
}));

// CHAT HISTORY
app.get('/api/conversations/:id/messages', auth, asyncHandler(async (req, res) => {
  if (!/^\d+$/.test(req.params.id))
    return res.status(400).json({ error: 'Неверный ID чата' });

  const access = await pool.query(
    `SELECT id FROM conversations
     WHERE id = $1 AND (user1_id = $2 OR user2_id = $2)`,
    [req.params.id, req.user.id]
  );

  if (!access.rowCount)
    return res.status(404).json({ error: 'Чат не найден' });

  const result = await pool.query(
    `SELECT m.id, m.sender_id, u.mell_id AS sender_mell_id,
       u.username AS sender_username, m.content, m.created_at, m.read_at
     FROM messages m
     JOIN users u ON u.id = m.sender_id
     WHERE m.conversation_id = $1
     ORDER BY m.id DESC LIMIT 100`,
    [req.params.id]
  );

  res.json({ messages: result.rows.reverse() });
}));

// SEND MESSAGE
app.post('/api/conversations/:id/messages', auth, asyncHandler(async (req, res) => {
  if (!/^\d+$/.test(req.params.id))
    return res.status(400).json({ error: 'Неверный ID чата' });

  if (typeof req.body.content !== 'string')
    return res.status(400).json({ error: 'Напиши сообщение' });

  const content = req.body.content.trim();

  if (!content || content.length > 4000)
    return res.status(400).json({ error: 'Сообщение должно содержать 1–4000 символов' });

  const access = await pool.query(
    `SELECT id FROM conversations
     WHERE id = $1 AND (user1_id = $2 OR user2_id = $2)`,
    [req.params.id, req.user.id]
  );

  if (!access.rowCount)
    return res.status(404).json({ error: 'Чат не найден' });

  const result = await pool.query(
    `INSERT INTO messages (conversation_id, sender_id, content)
     VALUES ($1, $2, $3)
     RETURNING id, conversation_id, sender_id, content, created_at`,
    [req.params.id, req.user.id, content]
  );

  const message = result.rows[0];

  io.to('conversation:' + req.params.id).emit('message:new', message);

  res.status(201).json({
    message: 'Сообщение отправлено',
    data: message
  });
}));

// SOCKET.IO AUTHENTICATION
io.use((socket, next) => {
  try {
    const token = socket.handshake.auth && socket.handshake.auth.token;

    if (!token)
      return next(new Error('Необходимо войти'));

    const user = jwt.verify(token, process.env.JWT_SECRET);
    socket.userId = String(user.id);
    next();
  } catch {
    next(new Error('Недействительный токен'));
  }
});

io.on('connection', socket => {
  socket.on('conversation:join', async (conversationId, callback) => {
    const reply = typeof callback === 'function' ? callback : () => {};

    try {
      if (!/^\d+$/.test(String(conversationId)))
        return reply({ error: 'Неверный ID чата' });

      const result = await pool.query(
        `SELECT id FROM conversations
         WHERE id = $1 AND (user1_id = $2 OR user2_id = $2)`,
        [conversationId, socket.userId]
      );

      if (!result.rowCount)
        return reply({ error: 'Нет доступа к чату' });

      await socket.join('conversation:' + conversationId);
      reply({ success: true });
    } catch {
      reply({ error: 'Ошибка подключения к чату' });
    }
  });

  socket.on('conversation:leave', conversationId => {
    if (/^\d+$/.test(String(conversationId)))
      socket.leave('conversation:' + conversationId);
  });
});


app.use((err, req, res, next) => {
  console.error('API error:', err.message);
  res.status(500).json({ error: 'Внутренняя ошибка сервера' });
});

async function start() {
  await pool.query('SELECT 1');
  console.log('MELLCHAT PostgreSQL connected');

  server.listen(process.env.PORT || 3000, '0.0.0.0', () => {
    console.log('MELLCHAT SERVER running');
  });
}

start().catch(error => {
  console.error('Startup error:', error);
  process.exit(1);
});
