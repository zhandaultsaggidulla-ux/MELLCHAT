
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

