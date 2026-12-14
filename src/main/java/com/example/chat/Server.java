package com.example.chat; //Объявление пакета консольного чата

import org.slf4j.Logger; //Импорт интерфейса логгера SLF4J
import org.slf4j.LoggerFactory; //Импорт фабрики логгеров SLF4J

import java.io.IOException; //Импорт исключения ввода-вывода при работе с сокетами
import java.net.ServerSocket; //Импорт серверного TCP-сокета
import java.net.Socket; //Импорт клиентского TCP-сокета
import java.util.ArrayList; //Импорт списка для формирования списка пользователей
import java.util.List; //Импорт интерфейса списка
import java.util.concurrent.ConcurrentHashMap; //Импорт потокобезопасной хеш-таблицы для хранения активных клиентов

public class Server { //Главный класс многопоточного сервера чата

    public static final int PORT = 8080; //Порт, на котором сервер принимает подключения
    private static final Logger logger = LoggerFactory.getLogger(Server.class); //Создание логгера SLF4J для класса Server

    //Потокобезопасная карта активных клиентов: ключ — никнейм, значение — обработчик клиента
    private static final ConcurrentHashMap<String, ClientHandler> clients = new ConcurrentHashMap<>();

    public static void main(String[] args) { //Точка входа серверного приложения
        logger.info("Запуск сервера чата на порту {}...", PORT); //Логируем старт сервера

        try (ServerSocket serverSocket = new ServerSocket(PORT)) { //Открываем серверный сокет с автозакрытием
            logger.info("Сервер успешно запущен и ожидает подключений."); //Подтверждаем готовность к работе

            while (true) { //Бесконечный цикл приёма новых клиентских подключений
                Socket clientSocket = serverSocket.accept(); //Блокируем поток до подключения нового клиента
                ClientHandler handler = new ClientHandler(clientSocket); //Создаём задачу-обработчик для нового сокета
                new Thread(handler).start(); //Запускаем обслуживание клиента в отдельном потоке
            }
        } catch (IOException e) { //Перехватываем критические ошибки запуска или работы сокета сервера
            logger.error("Критическая ошибка сервера на порту {}", PORT, e); //Записываем ошибку в консоль и в errors.log
        }
    }

    public static boolean registerClient(String nickname, ClientHandler handler) { //Потокобезопасная регистрация никнейма
        //putIfAbsent атомарно добавляет пару, только если такого никнейма ещё нет в чате
        return clients.putIfAbsent(nickname, handler) == null; //Возвращаем true, если никнейм свободен и занят успешно
    }

    public static void removeClient(String nickname) { //Удаление клиента из списка активных при отключении
        if (nickname != null) { //Проверяем, что клиент успел зарегистрировать никнейм
            clients.remove(nickname); //Удаляем запись из потокобезопасной карты
            logger.info("Пользователь отключился: {}", nickname); //Логируем выход пользователя
        }
    }

    public static List<String> getConnectedNicknames() { //Получение актуального списка никнеймов онлайн
        return new ArrayList<>(clients.keySet()); //Возвращаем копию ключей карты в виде списка
    }

    public static void sendBroadcast(String sender, String text) { //Отправка широковещательного сообщения всем клиентам
        logger.info("Сообщение | Отправитель: {} | Получатель: ALL | Текст: {}", sender, text); //Логируем входящее сообщение
        String formatted = "[" + sender + " -> ALL]: " + text; //Формируем строку строго по требуемому шаблону
        for (ClientHandler client : clients.values()) { //Проходим по всем подключённым обработчикам клиентов
            client.sendMessage(formatted); //Отправляем сформированное сообщение каждому клиенту
        }
    }

    public static boolean sendPrivate(String sender, String recipient, String text) { //Отправка личного сообщения
        logger.info("Сообщение | Отправитель: {} | Получатель: {} | Текст: {}", sender, recipient, text); //Логируем входящее сообщение
        ClientHandler target = clients.get(recipient); //Ищем обработчик указанного получателя по никнейму
        if (target == null) { //Если получатель не найден или уже вышел из чата
            logger.warn("Попытка отправить личное сообщение несуществующему пользователю: {} -> {}", sender, recipient); //Пишем предупреждение в консоль и errors.log
            return false; //Сообщаем отправителю, что доставка невозможна
        }
        String formatted = "[" + sender + " -> " + recipient + "]: " + text; //Формируем строку личного сообщения по шаблону
        target.sendMessage(formatted); //Отправляем сообщение только выбранному получателю
        ClientHandler senderHandler = clients.get(sender); //Получаем обработчик самого отправителя
        if (senderHandler != null && !sender.equals(recipient)) { //Если отправитель не писал сам себе
            senderHandler.sendMessage(formatted); //Дублируем отправленное сообщение в консоль отправителя для истории
        }
        return true; //Подтверждаем успешную доставку
    }
}