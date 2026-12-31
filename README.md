# Unknown Mod

Server-first Fabric-мод для эксперимента социальной дедукции. Все скрытые игроки используют **одинаковую** анонимную личность; временный reveal раскрывает одного выбранного игрока по существующим правилам эксперимента.

## Возможности

- Общий анонимный ник и скин для всех скрытых игроков.
- Viewer-aware отображение: игрок видит себя настоящим, остальных — анонимными, раскрытого — настоящим.
- Reveal/cancel без перезахода: ник, скин, tab и красная подсветка синхронизируются пакетами.
- Скрытие нераскрытых игроков из tab и command suggestions.
- Ghost-состояние после смерти и сохранение reveal/ghost в данных мира.
- Админские команды, диагностика и audit-записи в серверном логе.
- Настраиваемый server-list ping с пустым hover sample.
- Клиентский мод **не обязателен по умолчанию**. Серверная пакетная фильтрация обеспечивает основное поведение для vanilla/Fabric-клиентов. Клиентская часть остаётся опциональным compatibility enhancement.

## Требования

- Minecraft `26.1.2`
- Fabric Loader `0.19.3+`
- Fabric API `0.151.0+26.1.2`
- Java `25+`
- Версия мода `4.4.0-alpha.3`, handshake protocol `1`.
- Для голосовой связи: Simple Voice Chat `2.6.22+26.1.2` на сервере и у игроков.

## Установка для теста

1. Установите Fabric API и `unknownmod-4.4.0-alpha.3.jar` в `mods/` сервера Fabric. Для теста на существующем мире сохраните резервную копию мира и `config/unknown/`, затем уберите прежний JAR UnknownMod из `mods/`.
2. Для игры по сети оставьте `online-mode=true`. При настройке Simple Voice Chat откройте указанный в `voicechat-server.properties` UDP-порт. Для NO NAME отключите группы (`enable_groups=false`) и голосовое взаимодействие режима наблюдателя (`spectator_interaction=false`, `spectator_player_possession=false`).
3. После старта проверьте `/unknown doctor`. Для проверки голосовой связи нужны клиенты с Simple Voice Chat; настройки выше не заменяют тест слышимости.

Это предварительная сборка: скрытие профилей и имён предметов проверено на уровне пакетов. Внешний вид скинов и плащей под аккаунтами Microsoft и маршрутизация голосового аудио между игроками и призраками пока не подтверждены.

## Сборка

```bash
export JAVA_HOME=/opt/jdk-25.0.3
export PATH="$JAVA_HOME/bin:$PATH"
./gradlew clean build
```

JAR: `build/libs/unknownmod-4.4.0-alpha.3.jar`.

Интеграционный smoke-test запускает локальный Fabric-сервер и проверяет старт, mixins, конфиг и регистрацию мода:

```bash
./scripts/test-server.sh
```

## Конфигурация

Файл: `config/unknown/config.yml`.

```yaml
anonymous:
  name: JustPlayer
  skin:
    texture: "base64 texture value"
    signature: "mojang signature"

client:
  required: false
  protocol-version: 1

ping:
  displayed-online: 19
  displayed-max: 20
  hide-sample: true
```

### Клиентская зависимость

`client.required: false` разрешает вход без клиентского UnknownMod. Если после игрового теста конкретный клиент показывает несовместимое кеширование профилей, временно включите `required: true`; bypass-игроки (`bot1`, `bot2` и список `bypass.players`) продолжат входить без мода.

Handshake отправляется только когда `client.required: true`.

### Безопасность конфига

- Значения проверяются при загрузке.
- При ошибке сохраняется рабочий объект конфига в памяти.
- Повреждённый файл копируется в `config.invalid-<timestamp>.yml`.
- Сохранение выполняется через временный файл и атомарную замену, если файловая система поддерживает её.
- Пользовательские значения экранируются перед MiniMessage.

## Основные команды

Все `/unknown` команды требуют прав gamemaster.

| Команда | Назначение |
|---|---|
| `/unknown online` | Реальные ники онлайн, по алфавиту, строками `- Nick` |
| `/unknown doctor` | Версия, protocol, client-required, online, identity count, active reveals |
| `/unknown inspect <player>` | UUID, reveal, ghost и bypass конкретного игрока |
| `/unknown reload` | Безопасная перезагрузка config/worldgen |
| `/unknown reveal <player>` | Ручной reveal по существующим правилам |
| `/unknown cancel [player]` | Отмена reveal |
| `/unknown bypass add/remove/list` | Управление клиентским bypass |
| `/unknown nickname <value>` | Общий анонимный ник |
| `/unknown skin <value>` | Общий анонимный скин |
| `/unknown debug` | Диагностический режим |

Административные изменения записываются в лог в формате `AUDIT actor=... action=... details=...`.

## Модель отображения

| Ситуация | Результат |
|---|---|
| Игрок смотрит на себя | Реальный профиль |
| Игрок смотрит на скрытого | Общий `anonymous.name` + `anonymous.skin` |
| Игрок смотрит на раскрытого | Реальный профиль + красная подсветка |
| Скрытый игрок в tab | Не отображается |
| Раскрытый игрок в tab | Отображается |
| Hover списка сервера | Имена отсутствуют; счётчик берётся из `ping.*` |

## Состояния

Фактическая логика использует три взаимосвязанных источника:

- `IdentityStore` — оригинальные UUID, ники и texture/signature; сохраняются атомарно в `config/unknown/identities.tsv`;
- `RevelationStateManager` — активные reveal и расписание в SavedData мира;
- `GhostStateManager` — выбывшие игроки в SavedData мира.

Допустимые игровые состояния: `HIDDEN`, `REVEALED`, `GHOST`. Reveal-механику и критерии выбора мод не расширяет, чтобы не менять эксперимент.

## Деплой

```bash
./scripts/deploy.sh
```

Скрипт выполняет clean build, копирует JAR через SSH alias `de`, перезапускает `minecraft.service` и проверяет `active` + строку `Done (`. Backup старого JAR не создаётся: восстановление выполняется сборкой нужной Git-версии.

Переопределение целей:

```bash
UNKNOWNMOD_DEPLOY_HOST=de \
UNKNOWNMOD_REMOTE_JAR=/home/minecraft/server/mods/unknownmod-4.3.jar \
./scripts/deploy.sh
```

## Ограничения проверки

Сборка и статические проверки не доказывают визуальное поведение клиента. После изменений packet/profile логики нужны минимум два клиента:

1. скрытый игрок виден другому как `JustPlayer` сразу при подходе;
2. собственный профиль остаётся настоящим;
3. reveal сразу показывает оригинальный профиль и красную подсветку;
4. cancel сразу возвращает общий профиль;
5. respawn и повторный вход не раскрывают скин;
6. vanilla-клиент входит при `client.required: false`.
