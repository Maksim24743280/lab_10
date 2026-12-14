package com.example.chat; //Объявление пакета консольного чата

import org.slf4j.Logger; //Импорт интерфейса логгера SLF4J
import org.slf4j.LoggerFactory; //Импорт фабрики логгеров SLF4J

import java.io.BufferedReader; //Импорт буферизованного символьного потока чтения
import java.io.IOException; //Импорт исключения ввода-вывода
import java.io.InputStreamReader; //Импорт моста от байтового потока к символьному
import java.io.OutputStreamWriter; //Импорт моста от символьного потока к байтовому
import java.io.PrintWriter; //Импорт удобного потока построчной записи
import java.net.Socket; //Импорт клиентского сокета
import java.nio.charset.StandardCharsets; //Импорт кодировки UTF-8 для корректной работы с кириллицей
import java.util.List; //Импорт интерфейса списка

public class ClientHandler implements Runnable { //Обработчик одного клиентского подключения в отдельном потоке

    private static final Logger logger = LoggerFactory.getLogger(ClientHandler.class); //Логгер SLF4J для обработчика

    private final Socket socket; //Сокет конкретного подключённого клиента
    private PrintWriter writer; //Исходящий поток для отправки строк этому клиенту
    private BufferedReader reader; //Входящий поток для чтения команд и сообщений от клиента
    private String nickname; //Никнейм данного клиента

    public ClientHandler(Socket socket) { //Конструктор обработчика
        this.socket = socket; //Сохраняем переданный сервером клиентский сокет
    }

    @Override
    public void run() { //Основной цикл обслуживания клиента в отдельном потоке
        try {
            //Инициализируем потоки чтения и записи в кодировке UTF-8 с автосбросом буфера (autoFlush = true)
            reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            writer = new PrintWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8), true);

            if (!authenticateClient()) { //Выполняем первичную регистрацию никнейма клиента
                return; //Если клиент разорвал соединение до ввода ника, завершаем поток
            }

            String line; //Переменная для очередной входящей строки протокола от клиента
            while ((line = reader.readLine()) != null) { //Читаем команды клиента до закрытия соединения
                if ("EXIT".equals(line)) { //Если клиент прислал команду корректного выхода
                    break; //Выходим из цикла чтения и переходим в блок finally для закрытия ресурсов
                } else if ("LIST".equals(line)) { //Если клиент запросил список подключённых пользователей
                    sendUserList(); //Отправляем актуальный список никнеймов
                } else if (line.startsWith("ALL:")) { //Если клиент отправил широковещательное сообщение
                    String text = line.substring(4); //Извлекаем текст сообщения после префикса "ALL:"
                    if (text.isBlank()) { //Проверяем, что сообщение не пустое
                        logger.warn("Пустое широковещательное сообщение от пользователя {}", nickname); //Логируем предупреждение в errors.log
                        sendMessage("[Сервер]: Нельзя отправить пустое сообщение."); //Уведомляем клиента
                    } else {
                        Server.sendBroadcast(nickname, text); //Рассылаем сообщение всем подключённым пользователям
                    }
                } else if (line.startsWith("PM:")) { //Если клиент отправил личное сообщение формата "PM:получатель:текст"
                    handlePrivateMessage(line.substring(3)); //Передаём полезную часть на разбор и отправку
                } else { //Если от клиента пришла неизвестная команда
                    logger.warn("Некорректный формат команды от {}: {}", nickname, line); //Фиксируем предупреждение в errors.log
                    sendMessage("[Сервер]: Неизвестная команда."); //Сообщаем клиенту об ошибке формата
                }
            }
        } catch (IOException e) { //Обрабатываем обрыв сети или ошибку чтения/записи сокета
            logger.warn("Соединение с клиентом {} прервано: {}", nickname != null ? nickname : socket.getRemoteSocketAddress(), e.getMessage());
        } finally { //Гарантированное освобождение всех ресурсов при любом завершении работы клиента
            closeConnection(); //Закрываем потоки, сокет и удаляем пользователя из списка активных
        }
    }

    private boolean authenticateClient() throws IOException { //Приём и проверка уникальности никнейма после подключения
        while (true) { //Повторяем до получения свободного корректного никнейма
            String proposedNick = reader.readLine(); //Читаем присланный клиентом никнейм
            if (proposedNick == null) { //Если клиент закрыл соединение
                return false; //Прерываем авторизацию
            }
            proposedNick = proposedNick.trim(); //Убираем пробелы по краям
            //Проверяем, что никнейм не пустой и не содержит двоеточие (служебный разделитель протокола)
            if (proposedNick.isEmpty() || proposedNick.contains(":")) {
                logger.warn("Клиент {} прислал некорректный никнейм: '{}'", socket.getRemoteSocketAddress(), proposedNick);
                sendMessage("NICK_INVALID"); //Сообщаем клиенту о недопустимом нике
                continue; //Ждём повторного ввода
            }
            if (Server.registerClient(proposedNick, this)) { //Пытаемся зарегистрировать ник на сервере
                this.nickname = proposedNick; //Фиксируем ник за текущим обработчиком
                sendMessage("NICK_OK"); //Подтверждаем клиенту успешный вход в чат
                logger.info("Пользователь подключился: {} ({})", nickname, socket.getRemoteSocketAddress()); //Логируем подключение
                return true; //Авторизация завершена успешно
            } else {
                logger.warn("Попытка подключения с занятым никнеймом: {}", proposedNick); //Пишем предупреждение в errors.log
                sendMessage("NICK_TAKEN"); //Сообщаем клиенту, что имя уже занято
            }
        }
    }

    private void sendUserList() { //Отправка списка онлайн-пользователей клиенту для выбора адресата
        List<String> users = Server.getConnectedNicknames(); //Запрашиваем список никнеймов у сервера
        String joined = String.join(",", users); //Объединяем никнеймы через запятую
        sendMessage("USER_LIST:" + joined); //Отправляем служебный ответ со списком пользователей
    }

    private void handlePrivateMessage(String payload) { //Разбор и отправка личного сообщения
        int separatorIndex = payload.indexOf(':'); //Ищем разделитель между именем получателя и текстом
        if (separatorIndex <= 0) { //Если формат нарушен
            logger.warn("Некорректный формат личного сообщения от {}: {}", nickname, payload); //Логируем предупреждение
            sendMessage("[Сервер]: Ошибка формата личного сообщения."); //Уведомляем клиента
            return; //Прерываем обработку
        }
        String recipient = payload.substring(0, separatorIndex).trim(); //Извлекаем никнейм получателя
        String text = payload.substring(separatorIndex + 1); //Извлекаем текст сообщения
        if (text.isBlank()) { //Проверяем, что текст не пустой
            logger.warn("Пустое личное сообщение от {} для {}", nickname, recipient); //Логируем предупреждение
            sendMessage("[Сервер]: Нельзя отправить пустое сообщение."); //Уведомляем клиента
            return; //Прерываем обработку
        }
        boolean delivered = Server.sendPrivate(nickname, recipient, text); //Пытаемся доставить сообщение адресату
        if (!delivered) { //Если адресат не найден
            sendMessage("[Сервер]: Пользователь '" + recipient + "' не найден в сети."); //Сообщаем отправителю
        }
    }

    public synchronized void sendMessage(String message) { //Потокобезопасная отправка строки в сокет клиента
        if (writer != null) { //Проверяем, что поток вывода инициализирован
            writer.println(message); //Записываем строку и отправляем её по сети
        }
    }

    private void closeConnection() { //Корректное закрытие сокета и потоков ввода-вывода клиента
        Server.removeClient(nickname); //Удаляем пользователя из карты активных клиентов сервера
        try {
            if (reader != null) reader.close(); //Закрываем поток чтения
        } catch (IOException e) {
            logger.error("Ошибка при закрытии BufferedReader клиента {}", nickname, e); //Логируем ошибку закрытия
        }
        if (writer != null) {
            writer.close(); //Закрываем поток записи
        }
        try {
            if (socket != null && !socket.isClosed()) socket.close(); //Закрываем сам клиентский сокет
        } catch (IOException e) {
            logger.error("Ошибка при закрытии Socket клиента {}", nickname, e); //Логируем ошибку закрытия сокета
        }
    }
}