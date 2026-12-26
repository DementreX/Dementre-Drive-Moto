package drive.dementre

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import java.net.InetAddress
import java.net.InetSocketAddress

@Composable
internal fun WifiPanel(connectivity: ConnectivityManager) {
    var address by remember { mutableStateOf("") }
    var target by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf("") }
    var retry by remember { mutableStateOf(false) }
    val octets = address.trim().split(".")
    val valid = octets.size == 4 && octets.all { part ->
        part.length in 1..3 && part.all { it in '0'..'9' } && part.toIntOrNull() in 0..255
    }
    OutlinedTextField(value = address, onValueChange = { address = it }, singleLine = true,
        enabled = target == null, label = { Text("IPv4 телефона с тестовым сервером Android Auto") })
    Text("На телефоне должен быть запущен сервер головного устройства, порт 5277")
    OutlinedButton(enabled = target == null, onClick = { retry = !retry }) {
        Text(if (retry) "Повтор при обрыве включён" else "Повтор при обрыве выключен")
    }
    OutlinedButton(enabled = valid, onClick = {
        status = ""
        target = if (target == null) address.trim() else null
    }) { Text(if (target == null) "Проверить Wi-Fi" else "Остановить") }
    if (status.isNotEmpty()) Text(status)
    LaunchedEffect(target) {
        val host = target ?: return@LaunchedEffect
        var pause = 1000L
        while (isActive) {
            status = "Запрашиваем версию по Wi-Fi…"
            try {
                val version = withContext(Dispatchers.IO) {
                    val network = connectivity.allNetworks.firstOrNull {
                        connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
                    } ?: throw java.io.IOException("Wi-Fi недоступен")
                    network.socketFactory.createSocket().use { socket ->
                        val ip = InetAddress.getByAddress(host.split(".").map { it.toInt().toByte() }.toByteArray())
                        socket.connect(InetSocketAddress(ip, 5277), 2500)
                        socket.soTimeout = 2500
                        exchangeVersion(socket.getInputStream(), socket.getOutputStream())
                    }
                }
                status = "Сервер ответил: версия " + version.first + "." + version.second
                break
            } catch (e: java.io.IOException) {
                status = "Обмен версиями не состоялся"
                if (!retry) break
                status += ". Повтор через " + pause / 1000 + " с"
                delay(pause)
                pause = (pause * 2).coerceAtMost(30000)
            }
        }
        target = null
    }
}
