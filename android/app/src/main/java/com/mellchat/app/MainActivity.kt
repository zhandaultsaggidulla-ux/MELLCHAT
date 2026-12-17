package com.mellchat.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private val Navy = Color(0xFF111323)
private val Purple = Color(0xFF7567E8)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Purple,
                    background = Navy,
                    surface = Color(0xFF20243A)
                )
            ) {
                MellChatApp()
            }
        }
    }
}

private object MellApi {
    fun call(
        path: String,
        method: String = "GET",
        body: JSONObject? = null,
        token: String? = null
    ): JSONObject {
        val connection = URL(
            BuildConfig.MELLCHAT_BASE_URL.trimEnd('/') + path
        ).openConnection() as HttpURLConnection

        try {
            connection.requestMethod = method
            connection.connectTimeout = 10000
            connection.readTimeout = 15000
            connection.setRequestProperty("Accept", "application/json")

            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty(
                    "Content-Type", "application/json; charset=utf-8"
                )
            }

            if (!token.isNullOrBlank()) {
                connection.setRequestProperty(
                    "Authorization", "Bearer $token"
                )
            }

            if (body != null) {
                connection.outputStream.use {
                    it.write(body.toString().toByteArray(Charsets.UTF_8))
                }
            }

            val code = connection.responseCode
            val stream = if (code in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream
            }

            val response = stream?.bufferedReader()?.use {
                it.readText()
            }.orEmpty()

            val json = if (response.isBlank()) {
                JSONObject()
            } else {
                JSONObject(response)
            }

            if (code !in 200..299) {
                throw Exception(
                    json.optString("error", "Ошибка сервера: $code")
                )
            }

            return json
        } finally {
            connection.disconnect()
        }
    }
}

@Composable
private fun MellChatApp() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember {
        context.getSharedPreferences("mellchat_session", 0)
    }
    val scope = rememberCoroutineScope()

    var username by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var register by remember { mutableStateOf(false) }
    var token by remember { mutableStateOf<String?>(null) }
    var user by remember { mutableStateOf<JSONObject?>(null) }
    var busy by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf("Подключение к MELLCHAT...") }

    LaunchedEffect(Unit) {
        val saved = prefs.getString("token", null)

        if (saved != null) {
            try {
                val result = withContext(Dispatchers.IO) {
                    MellApi.call("/api/me", token = saved)
                }
                token = saved
                user = result.getJSONObject("user")
                message = ""
            } catch (e: Exception) {
                prefs.edit().remove("token").apply()
                message = "Войдите в свой аккаунт"
            }
        } else {
            message = "Добро пожаловать!"
        }

        busy = false
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Navy
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Spacer(Modifier.height(35.dp))

            Text(
                "MELLCHAT",
                fontSize = 34.sp,
                fontWeight = FontWeight.ExtraBold,
                color = Color.White
            )

            Text(
                "Твой мир общения",
                color = Color.LightGray,
                fontSize = 15.sp
            )

            Spacer(Modifier.height(35.dp))

            if (busy) {
                CircularProgressIndicator(color = Purple)
            } else if (user != null) {
                Text(
                    "Привет, ${user!!.optString("username")}!",
                    color = Color.White,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold
                )

                Spacer(Modifier.height(18.dp))

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = Color(0xFF20243A)
                    )
                ) {
                    Column(Modifier.padding(20.dp)) {
                        Text("ТВОЙ MELLCHAT ID", color = Color.LightGray)
                        Text(
                            user!!.optString("mell_id"),
                            color = Color.White,
                            fontSize = 23.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            user!!.optString("email"),
                            color = Color.LightGray
                        )
                    }
                }

                Spacer(Modifier.height(20.dp))

                Button(
                    onClick = {
                        prefs.edit().remove("token").apply()
                        token = null
                        user = null
                        email = ""
                        password = ""
                        message = "Вы вышли из аккаунта"
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Выйти")
                }
            } else {
                Text(
                    if (register) "Создать аккаунт" else "Вход в аккаунт",
                    color = Color.White,
                    fontSize = 23.sp,
                    fontWeight = FontWeight.Bold
                )

                Spacer(Modifier.height(20.dp))

                if (register) {
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text("Имя пользователя") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    Spacer(Modifier.height(10.dp))
                }

                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text("Email") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )

                Spacer(Modifier.height(10.dp))

                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Пароль (от 8 символов)") },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )

                Spacer(Modifier.height(18.dp))

                Button(
                    onClick = {
                        scope.launch {
                            busy = true
                            message = ""

                            var failedStage = "подготовка данных"

                            try {
                                val body = JSONObject().apply {
                                    put("email", email.trim())
                                    put("password", password)
                                    if (register) {
                                        put("username", username.trim())
                                    }
                                }

                                failedStage = if (register) "регистрация" else "вход"
                                message = if (register) "Создаю аккаунт..." else "Выполняю вход..."

                                val result = withContext(Dispatchers.IO) {
                                    MellApi.call(
                                        if (register) "/api/register"
                                        else "/api/login",
                                        "POST",
                                        body
                                    )
                                }

                                message = "Аккаунт создан. Загружаю профиль..."

                                val newToken = result.getString("token")

                                prefs.edit()
                                    .putString("token", newToken)
                                    .apply()

                                failedStage = "загрузка профиля"
                                val profile = withContext(Dispatchers.IO) {
                                    MellApi.call("/api/me", token = newToken)
                                }

                                token = newToken
                                user = profile.getJSONObject("user")
                                password = ""
                                message = "Успешно!"
                            } catch (e: Exception) {
                                message = "Ошибка: $failedStage (${e.javaClass.simpleName}): ${e.message}"
                            }

                            busy = false
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        if (busy) "Подождите..."
                        else if (register) "Зарегистрироваться"
                        else "Войти"
                    )
                }

                TextButton(
                    onClick = {
                        register = !register
                        message = ""
                    }
                ) {
                    Text(
                        if (register) "Уже есть аккаунт? Войти"
                        else "Нет аккаунта? Регистрация"
                    )
                }
            }

            Spacer(Modifier.height(18.dp))

            Text(
                message,
                color = if (message.contains("Ошибка") ||
                    message.contains("занят") ||
                    message.contains("Неверный")
                ) Color(0xFFFF8A80) else Color(0xFFB9B9D8)
            )

            Spacer(Modifier.height(35.dp))
        }
    }
}
