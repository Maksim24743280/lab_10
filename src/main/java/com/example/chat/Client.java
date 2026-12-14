package com.example.chat; //Объявление пакета консольного чата

import java.io.BufferedReader; //Импорт буферизованного потока чтения из сокета
import java.io.IOException; //Импорт исключения ввода-вывода
import java.io.InputStreamReader; //Импорт преобразователя байтов в символы
import java.io.OutputStreamWriter; //Импорт преобразователя символов в байты
import java.io.PrintWriter; //Импорт потока записи строк в сокет
import java.net.Socket; //Импорт клиентского TCP-сокета
import java.nio.charset.StandardCharsets; //Импорт кодировки UTF-8
import java.util.Scanner; //Импорт сканера для чтения пользовательского ввода с консоли
import java.util.concurrent.BlockingQueue; //Импорт потокобезопасной блокирующей очереди для синхронизации ответа сервера
import java.util.concurrent.LinkedBlockingQueue; //Импорт реализации блокирующей очереди
import java.util.concurrent.TimeUnit; //Импорт единиц измерения времени для ожидания ответа

public class Client { //Класс консольного клиента чата

    private static final String HOST = "localhost"; //Адрес сервера для подключения
    private static final int PORT = 8080; //Порт сервера для подключения

    //Очередь для передачи списка пользователей из фонового потока чтения в основной поток меню
    private static final BlockingQueue<String> userListQueue = new LinkedBlockingQueue<>();
    private static volatile boolean running = true; //Флаг активности клиентского приложения

    public static void main(String[] args) { //Точка входа клиентского приложения
        Scanner scanner = new Scanner(System.in, StandardCharsets.UTF_8); //Сканер для чтения ввода пользователя

        //Запрашиваем никнейм перед установкой соединения согласно заданию №2
        String nickname = promptNickname(scanner);

        Socket socket = null; //Переменная клиентского сокета
        BufferedReader reader = null; //Поток чтения ответов от сервера
        PrintWriter writer = null; //Поток отправки команд и сообщений на сервер

        try {
            socket = new Socket(HOST, PORT); //Устанавливаем TCP-соединение с сервером
            reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            writer = new PrintWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8), true);

            //Отправляем никнейм на сервер сразу после установки соединения и ждём подтверждения
            while (true) {
                writer.println(nickname); //Отправляем ник на сервер
                String authResponse = reader.readLine(); //Читаем ответ сервера
                if ("NICK_OK".equals(authResponse)) { //Если сервер принял никнейм
                    System.out.println("Успешное подключение к чату под именем: " + nickname);
                    break; //Переходим к работе в чате
                } else if ("NICK_TAKEN".equals(authResponse)) { //Если никнейм уже занят другим клиентом
                    System.out.println("Этот никнейм уже занят. Выберите другой.");
                    nickname = promptNickname(scanner); //Повторно запрашиваем никнейм
                } else if ("NICK_INVALID".equals(authResponse)) { //Если никнейм содержит запрещённые символы
                    System.out.println("Некорректный никнейм (не используйте символ ':').");
                    nickname = promptNickname(scanner); //Повторно запрашиваем никнейм
                } else {
                    System.out.println("Неожиданный ответ сервера. Завершение работы.");
                    return; //Выходим при сбое протокола
                }
            }

            //Запускаем отдельный фоновый поток для непрерывного приёма входящих сообщений от сервера
            BufferedReader finalReader = reader; //Финальная ссылка для передачи в лямбда-выражение потока
            Thread listenerThread = new Thread(() -> listenServer(finalReader)); //Создаём поток прослушивания
            listenerThread.setDaemon(true); //Помечаем поток как демон, чтобы он не блокировал завершение JVM
            listenerThread.start(); //Запускаем поток приёма сообщений

            //Основной цикл пользовательского меню в главном потоке
            while (running) {
                System.out.println("\nВыберите действие:");
                System.out.println("1 — Отправить широковещательное сообщение (всем)");
                System.out.println("2 — Отправить личное сообщение");
                System.out.println("3 — Выйти из чата");
                System.out.print("> ");

                if (!scanner.hasNextLine()) { //Если поток консольного ввода закрыт (например, Ctrl+D / Ctrl+Z)
                    break; //Завершаем цикл
                }
                String choice = scanner.nextLine().trim(); //Считываем выбранный пункт меню

                switch (choice) {
                    case "1" -> { //Широковещательное сообщение
                        System.out.print("Введите сообщение для всех: ");
                        String text = scanner.nextLine(); //Читаем текст сообщения
                        if (!text.isBlank()) { //Проверяем, что сообщение не пустое
                            writer.println("ALL:" + text); //Отправляем на сервер с префиксом ALL:
                        } else {
                            System.out.println("Сообщение не может быть пустым.");
                        }
                    }
                    case "2" -> handlePrivateFlow(scanner, writer); //Запускаем сценарий отправки личного сообщения
                    case "3" -> { //Корректный выход из чата
                        running = false; //Останавливаем основной цикл
                        writer.println("EXIT"); //Уведомляем сервер о штатном закрытии подключения
                        System.out.println("Отключение от сервера...");
                    }
                    default -> System.out.println("Неверный выбор. Введите 1, 2 или 3."); //Защита от неверного ввода
                }
            }
        } catch (IOException e) { //Обработка ошибки подключения к серверу
            System.out.println("Не удалось подключиться к серверу " + HOST + ":" + PORT + " (" + e.getMessage() + ")");
        } finally { //Блок гарантированного закрытия всех сетевых и консольных ресурсов клиента (Задание №8)
            running = false; //Фиксируем остановку работы
            closeResources(reader, writer, socket, scanner); //Закрываем потоки и сокет
            System.out.println("Соединение закрыто.");
        }
    }

    private static String promptNickname(Scanner scanner) { //Запрос корректного никнейма у пользователя
        while (true) {
            System.out.print("Введите ваш никнейм: ");
            String nick = scanner.nextLine().trim(); //Считываем строку и обрезаем пробелы
            if (!nick.isEmpty() && !nick.contains(":")) { //Проверяем валидность никнейма
                return nick; //Возвращаем корректный никнейм
            }
            System.out.println("Никнейм не должен быть пустым или содержать символ ':'.");
        }
    }

    private static void handlePrivateFlow(Scanner scanner, PrintWriter writer) { //Сценарий отправки личного сообщения
        userListQueue.clear(); //Очищаем очередь от возможных устаревших ответов
        writer.println("LIST"); //Запрашиваем у сервера актуальный список подключённых пользователей

        try {
            //Ожидаем ответ со списком пользователей от фонового потока чтения максимум 3 секунды
            String rawUsers = userListQueue.poll(3, TimeUnit.SECONDS);
            if (rawUsers == null || rawUsers.isEmpty()) { //Если список не пришёл или пуст
                System.out.println("Не удалось получить список пользователей.");
                return;
            }

            String[] users = rawUsers.split(","); //Разделяем строку никнеймов в массив
            System.out.println("Подключённые пользователи:");
            for (int i = 0; i < users.length; i++) { //Выводим нумерованный список пользователей на экран
                System.out.println((i + 1) + ". " + users[i]);
            }

            System.out.print("Введите номер или никнейм получателя: ");
            String targetInput = scanner.nextLine().trim(); //Считываем выбор пользователя
            String recipient = resolveRecipient(targetInput, users); //Определяем никнейм получателя по номеру или имени

            if (recipient == null) { //Если пользователь ввёл несуществующий номер или ник
                System.out.println("Выбран неверный получатель.");
                return;
            }

            System.out.print("Введите личное сообщение для " + recipient + ": ");
            String text = scanner.nextLine(); //Считываем текст личного сообщения
            if (!text.isBlank()) { //Проверяем, что сообщение не пустое
                writer.println("PM:" + recipient + ":" + text); //Отправляем личное сообщение на сервер
            } else {
                System.out.println("Сообщение не может быть пустым.");
            }
        } catch (InterruptedException e) { //Обработка прерывания потока ожидания
            Thread.currentThread().interrupt(); //Восстанавливаем флаг прерывания потока
            System.out.println("Ожидание списка пользователей прервано.");
        }
    }

    private static String resolveRecipient(String input, String[] users) { //Определение получателя по номеру из списка или по нику
        try {
            int index = Integer.parseInt(input) - 1; //Пробуем интерпретировать ввод как порядковый номер
            if (index >= 0 && index < users.length) { //Если номер попадает в границы списка
                return users[index]; //Возвращаем соответствующий никнейм
            }
        } catch (NumberFormatException ignored) { //Если введено не число, проверяем совпадение по имени
        }
        for (String user : users) { //Ищем точное совпадение среди активных пользователей
            if (user.equals(input)) {
                return user; //Возвращаем найденный никнейм
            }
        }
        return null; //Получатель не найден
    }

    private static void listenServer(BufferedReader reader) { //Фоновый метод чтения всех входящих сообщений от сервера
        try {
            String serverMessage; //Очередная строка от сервера
            while (running && (serverMessage = reader.readLine()) != null) { //Читаем, пока соединение открыто
                if (serverMessage.startsWith("USER_LIST:")) { //Если пришёл ответ на команду LIST
                    userListQueue.offer(serverMessage.substring(10)); //Передаём список в очередь для меню выбора адресата
                } else { //Иначе это обычное или личное сообщение чата
                    System.out.println("\n" + serverMessage); //Выводим сообщение в формате [отправитель -> получатель]: текст
                    System.out.print("> "); //Восстанавливаем приглашение ко вводу в консоли
                }
            }
        } catch (IOException e) { //Если сервер закрыл сокет или оборвалась связь
            if (running) { //Выводим уведомление только если клиент сам не инициировал выход
                System.out.println("\nСоединение с сервером потеряно.");
                running = false; //Сигнализируем главному потоку о завершении
            }
        }
    }

    private static void closeResources(BufferedReader reader, PrintWriter writer, Socket socket, Scanner scanner) { //Закрытие ресурсов клиента
        try {
            if (reader != null) reader.close(); //Закрываем входной поток сокета
        } catch (IOException ignored) {
        }
        if (writer != null) {
            writer.close(); //Закрываем выходной поток сокета
        }
        try {
            if (socket != null && !socket.isClosed()) socket.close(); //Закрываем TCP-сокет клиента
        } catch (IOException ignored) {
        }
        scanner.close(); //Закрываем консольный сканер
    }
}