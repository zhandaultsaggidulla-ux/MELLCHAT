package com.mellchat.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

private val ChatSurface = Color(0xFF20243A)

@Composable
fun MessengerScreen(
    token: String,
    user: JSONObject,
    onLogout: () -> Unit
) {
    var tab by remember { mutableIntStateOf(0) }

    Scaffold(
        containerColor = Color(0xFF111323),
        bottomBar = {
            NavigationBar(containerColor = ChatSurface) {
                listOf("Чаты", "Друзья", "Поиск", "Профиль").forEachIndexed { index, name ->
                    NavigationBarItem(
                        selected = tab == index,
                        onClick = { tab = index },
                        icon = {
                            Text(
                                listOf("✉", "♟", "⌕", "●")[index],
                                fontSize = 20.sp
                            )
                        },
                        label = { Text(name) }
                    )
                }
            }
        }
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when (tab) {
                0 -> ChatsTab(token)
                1 -> FriendsTab(token)
                2 -> SearchTab(token)
                3 -> ProfileTab(user, onLogout)
            }
        }
    }
}

@Composable
private fun ChatsTab(token: String) {
    var conversations by remember { mutableStateOf(listOf<JSONObject>()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<JSONObject?>(null) }

    suspend fun load() {
        try {
            val result = withContext(Dispatchers.IO) {
                MellApi.call("/api/conversations", token = token)
            }
            val array = result.optJSONArray("conversations")
            conversations = (0 until (array?.length() ?: 0)).map {
                array!!.getJSONObject(it)
            }
            error = ""
        } catch (e: Exception) {
            error = e.message ?: "Ошибка загрузки"
        }
        loading = false
    }

    LaunchedEffect(token) { load() }

    if (selected != null) {
        ChatRoom(
            token = token,
            conversation = selected!!,
            onBack = { selected = null }
        )
    } else {
        Column(Modifier.fillMaxSize().padding(18.dp)) {
            Text("Мои чаты", color = Color.White, fontSize = 27.sp)
            Spacer(Modifier.height(16.dp))

            when {
                loading -> CircularProgressIndicator()
                error.isNotBlank() -> Text(error, color = Color(0xFFFF8A80))
                conversations.isEmpty() -> Text(
                    "Пока нет переписок. Найди друга во вкладке «Поиск».",
                    color = Color.LightGray
                )
                else -> LazyColumn {
                    items(conversations) { chat ->
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 5.dp)
                                .clickable { selected = chat },
                            colors = CardDefaults.cardColors(
                                containerColor = ChatSurface
                            )
                        ) {
                            Column(Modifier.padding(16.dp)) {
                                Text(
                                    chat.optString("username", "Пользователь"),
                                    color = Color.White,
                                    fontSize = 18.sp
                                )
                                Text(
                                    chat.optString("last_message", "Начать переписку"),
                                    color = Color.LightGray
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatRoom(
    token: String,
    conversation: JSONObject,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var messages by remember { mutableStateOf(listOf<JSONObject>()) }
    var draft by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }

    val id = conversation.optLong("id")

    suspend fun loadMessages() {
        try {
            val result = withContext(Dispatchers.IO) {
                MellApi.call("/api/conversations/$id/messages", token = token)
            }
            val array = result.optJSONArray("messages")
            messages = (0 until (array?.length() ?: 0)).map {
                array!!.getJSONObject(it)
            }
            error = ""
        } catch (e: Exception) {
            error = e.message ?: "Ошибка загрузки сообщений"
        }
        loading = false
    }

    LaunchedEffect(id) { loadMessages() }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("← Назад") }
            Text(
                conversation.optString("username", "Переписка"),
                color = Color.White,
                fontSize = 20.sp
            )
        }

        if (loading) CircularProgressIndicator()
        else LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            reverseLayout = false
        ) {
            items(messages) { msg ->
                Card(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    colors = CardDefaults.cardColors(containerColor = ChatSurface)
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(
                            msg.optString("sender_username", "Пользователь"),
                            color = Color(0xFFB9B0FF)
                        )
                        Text(msg.optString("content"), color = Color.White)
                    }
                }
            }
        }

        if (error.isNotBlank()) Text(error, color = Color(0xFFFF8A80))

        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Сообщение...") },
                maxLines = 3
            )
            Button(
                onClick = {
                    val text = draft.trim()
                    if (text.isNotEmpty()) scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                MellApi.call(
                                    "/api/conversations/$id/messages",
                                    "POST",
                                    JSONObject().put("content", text),
                                    token
                                )
                            }
                            draft = ""
                            loadMessages()
                        } catch (e: Exception) {
                            error = e.message ?: "Не удалось отправить"
                        }
                    }
                },
                enabled = draft.isNotBlank()
            ) { Text("➤") }
        }
    }
}

@Composable
private fun FriendsTab(token: String) {
    var friends by remember { mutableStateOf(listOf<JSONObject>()) }
    var requests by remember { mutableStateOf(listOf<JSONObject>()) }
    var error by remember { mutableStateOf("") }

    LaunchedEffect(token) {
        try {
            val result = withContext(Dispatchers.IO) {
                MellApi.call("/api/friends", token = token)
            }
            val array = result.optJSONArray("friends")
            friends = (0 until (array?.length() ?: 0)).map {
                array!!.getJSONObject(it)
            }

            val incoming = withContext(Dispatchers.IO) {
                MellApi.call("/api/friends/requests", token = token)
            }
            val requestArray = incoming.optJSONArray("requests")
            requests = (0 until (requestArray?.length() ?: 0)).map {
                requestArray!!.getJSONObject(it)
            }
        } catch (e: Exception) {
            error = e.message ?: "Ошибка загрузки"
        }
    }

    Column(Modifier.fillMaxSize().padding(18.dp)) {
        Text("Друзья", color = Color.White, fontSize = 27.sp)
        if (error.isNotBlank()) Text(error, color = Color(0xFFFF8A80))

        Text("Заявки", color = Color(0xFFB9B0FF), modifier = Modifier.padding(top = 16.dp))
        if (requests.isEmpty()) Text("Новых заявок нет", color = Color.LightGray)

        requests.forEach { request ->
            Card(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                colors = CardDefaults.cardColors(containerColor = ChatSurface)
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text(request.optString("username"), color = Color.White)
                    Row {
                        Button(onClick = {
                            // Принятие заявки подключим следующим этапом.
                        }) { Text("Заявка") }
                    }
                }
            }
        }

        Text("Мои друзья", color = Color(0xFFB9B0FF), modifier = Modifier.padding(top = 16.dp))
        if (friends.isEmpty()) Text("Пока нет друзей", color = Color.LightGray)
        friends.forEach { friend ->
            Text(
                "${friend.optString("username")} · ${friend.optString("mell_id")}",
                color = Color.White,
                modifier = Modifier.padding(10.dp)
            )
        }
    }
}

@Composable
private fun SearchTab(token: String) {
    val scope = rememberCoroutineScope()
    var mellId by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<JSONObject?>(null) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().padding(18.dp)) {
        Text("Поиск людей", color = Color.White, fontSize = 27.sp)
        Spacer(Modifier.height(16.dp))

        OutlinedTextField(
            value = mellId,
            onValueChange = { mellId = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("MELL ID") },
            singleLine = true
        )

        Button(
            onClick = {
                scope.launch {
                    busy = true
                    result = null
                    try {
                        val found = withContext(Dispatchers.IO) {
                            MellApi.call(
                                "/api/users/${java.net.URLEncoder.encode(mellId.trim(), "UTF-8")}",
                                token = token
                            )
                        }
                        result = found.optJSONObject("user")
                        message = if (result == null) "Пользователь не найден" else ""
                    } catch (e: Exception) {
                        message = e.message ?: "Ошибка поиска"
                    }
                    busy = false
                }
            },
            enabled = mellId.isNotBlank() && !busy,
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (busy) "Поиск..." else "Найти") }

        result?.let { found ->
            Card(
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                colors = CardDefaults.cardColors(containerColor = ChatSurface)
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text(found.optString("username"), color = Color.White, fontSize = 20.sp)
                    Text(found.optString("mell_id"), color = Color.LightGray)
                    Button(onClick = {
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) {
                                    MellApi.call(
                                        "/api/friends/request",
                                        "POST",
                                        JSONObject().put("mellId", found.optString("mell_id")),
                                        token
                                    )
                                }
                                message = "Заявка отправлена"
                            } catch (e: Exception) {
                                message = e.message ?: "Не удалось отправить заявку"
                            }
                        }
                    }) { Text("Добавить в друзья") }
                }
            }
        }

        if (message.isNotBlank()) {
            Text(message, color = Color.LightGray, modifier = Modifier.padding(top = 12.dp))
        }
    }
}

@Composable
private fun ProfileTab(user: JSONObject, onLogout: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text("Профиль", color = Color.White, fontSize = 28.sp)
        Spacer(Modifier.height(24.dp))
        Text(user.optString("username"), color = Color.White, fontSize = 23.sp)
        Text(user.optString("mell_id"), color = Color(0xFFB9B0FF), fontSize = 20.sp)
        Text(user.optString("email"), color = Color.LightGray)
        Spacer(Modifier.height(28.dp))
        Button(onClick = onLogout) { Text("Выйти из аккаунта") }
    }
}
