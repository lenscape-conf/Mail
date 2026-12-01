# Mail

Простой Paper/Spigot-плагин для отправки предметов игрокам через `/mail`.

## Возможности

- `/mail`, `/mail box`, `/mail open` — открыть почтовый ящик
- `/mail send <игрок> [кол-во]` — отправить предмет из руки
- Пагинация почтового ящика (до 45 посылок на страницу)
- Уведомление при входе, если есть посылки

## Конфиг

`plugins/Mail/config.yml`:

```yml
max-mailbox-size: 100
notify-on-join: true

messages:
  only-players: "&#FF7F8FТолько для игроков."
  usage-send: "&#FF7F8FИспользование: /mail send <игрок> [количество]"
  player-never-joined: "&#FF7F8FТакой игрок никогда не заходил на сервер."
  cannot-send-self: "&#FF7F8FНельзя отправить посылку самому себе."
  hold-item: "&#FF7F8FДержи предмет в руке, который хочешь отправить."
  invalid-amount: "&#FF7F8FНеверное количество."
  amount-range: "&#FF7F8FКоличество должно быть от 1 до %max%."
  mailbox-full: "&#FF7F8FПочтовый ящик игрока переполнен, попробуй позже."
  save-error-send: "&#FF7F8FНе удалось отправить посылку: ошибка сохранения. Попробуй позже."
  sent: "&#B8D8A0Отправлено &#FDE8EF%amount%x %item% &#B8D8A0игроку &#FA758A%player%&#B8D8A0."
  received: "&#FFE580Тебе пришла посылка от &#FA758A%sender%&#FFE580! Забрать: &#FDE8EF/mail box"
  help: "&#B58B9B/mail &#8E6C7B— открыть посылки | &#B58B9B/mail send <игрок> [кол-во] &#8E6C7B— отправить предмет из руки"
  gui-title: "&#FA758AПочта &#8E6C7B(%page%/%pages%)"
  gui-from: "&#B58B9BОт: &#FDE8EF%sender%"
  gui-date: "&#B58B9BДата: &#FDE8EF%date%"
  gui-take: "&#FFE580Нажмите, чтобы забрать"
  gui-prev: "&#FA758A← Предыдущая страница"
  gui-next: "&#FA758AСледующая страница →"
  gui-info: "&#B58B9BПосылок: &#FDE8EF%count%"
  inventory-full: "&#FF7F8FВ инвентаре нет места."
  save-error-claim: "&#FF7F8FНе удалось забрать посылку: ошибка сохранения. Попробуй ещё раз."
  claimed: "&#B8D8A0Забрано: &#FDE8EF%item%"
  claimed-partial: "&#FFE580Забрано частично: &#FDE8EF%amount%x %item%&#FFE580. Осталось в почте: &#FDE8EF%remaining%&#FFE580."
  join-notify: "&#FFE580У тебя &#FDE8EF%count% &#FFE580посылок в почте! Забрать: &#FDE8EF/mail box"
```

Все сообщения настраиваются через `messages.*`, поддерживаются `&`-коды и hex `&#RRGGBB`.

## Сборка

Требования: Java 21, Maven.

```bash
mvn -DskipTests package
```

Готовый JAR: `target/mail-1.1.0.jar`

## Исправления в 1.1.0

- Исправлена потеря предметов при частичном получении, когда в инвентаре не хватает места для стака.
- Добавлена пагинация GUI, чтобы можно было забирать посылки после 54-й.
- Ошибки сохранения обрабатываются безопаснее: при неудачной записи выполняется откат выдачи.
- Добавлен tab-complete для `/mail`.
- Более безопасное разрешение offline-игроков и null-safe имя получателя.
- Формат даты переведён на `DateTimeFormatter`.
