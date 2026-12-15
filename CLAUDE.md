# HoroNet (раніше Holo Menus) — контекст для Claude Code

Мод для NeoForge 1.21.1, який Дмитро пише для своєї збірки **OriTech Academy** (Prism Launcher). Він
грає по LAN із другом **Vl_D**: Дмитро хостить, у друга піратський лаунчер, LAN відкривається через
`mcwifipnp`. Відповідай українською. Код і коментарі в коді англійською.

## Що робить мод (мета)
1. **Голограми.** Інші гравці бачать GUI, які в тебе відкриті (скриня, пічка, машина, за бажанням
   інвентар E), як напівпрозорі вигнуті панелі в стилі ванілі на широкій дузі навколо гравця. Видно
   всі вікна: активне й закріплені, маленькі й напівпрозорі. Твій власний екран лишається ванільним,
   тому JEI, EMI, Mouse Tweaks і сортування працюють.
2. **Закріплення вікон блоків.** Кнопка-шпилька над правим верхнім кутом вікна. Закріплені вікна стають
   вкладками над головним вікном, як у креативі (іконка = блок). Порядок стабільний: інвентар → закріплені
   в порядку закріплення → тимчасова вкладка відкритого, але не закріпленого блока. Клік по вкладці
   перемикає вікно: сервер перевідкриває блок. Відкріпити можна лише шпилькою або «x»
   (ПКМ по вкладці не відкріплює).
3. **Snap як у Windows.** Вкладку можна перетягнути в зону зліва, справа чи знизу. Під час перетягування
   видно живий попередній перегляд перестановки, усе анімовано (lerp). Кількість вікон обмежена розміром
   екрана із запасом `reservedSideSpace` (80 px GUI) з кожного боку для JEI/EMI. Вікна передають JEI та
   EMI зони, які ті мають оминати.
4. **Пряме перенесення предметів** між відкритим вікном і закріпленими сховищами без перемикання
   (ЛКМ/ПКМ/Shift). Правило кліку: переносити лише якщо `slot.transferable && (є щось на курсорі || слот
   не порожній)`, інакше активувати те вікно. Відпускання кнопки над нашим UI ніколи не викидає предмет.
5. **v0.7.0 (найсвіжіше, ще НЕ тестувалося в грі):** заповнення рецепта в JEI/EMI добирає відсутні
   інгредієнти із закріплених скринь.

## Збірка
- Шаблон: офіційний MDK NeoForge `MDK-1.21.1-ModDevGradle`. Папку `src` цього проєкту кладуть замість
  `src` шаблону. `gradle.properties`: `neo_version=21.1.218`, `mod_id=horonet`,
  `mod_name=HoroNet`, `mod_license=MIT`, `mod_version=0.11.0`, `mod_group_id=io.github.horonet`.
- `build.gradle`: репозиторії `https://maven.blamejared.com/` і `https://maven.terraformersmc.com/`;
  залежності `compileOnly "mezz.jei:jei-1.21.1-neoforge-api:19.21.0.247"` і
  `compileOnly "dev.emi:emi-neoforge:1.1.22+1.21.1:api"`.
- JDK 21 (Temurin, з `JAVA_HOME`). Збирати командою `gradlew.bat clean build`. Jar з'являється в
  `build/libs`.
- `templates/META-INF/neoforge.mods.toml` використовує лише ключі, які є в шаблоні (`mod_authors` там
  немає, через нього раніше падала збірка). Діапазон NeoForge: `[21.1.0,)`.
- Після збірки треба видалити приклад `com/example` з MDK, інакше ExampleMod потрапить у jar і гра впаде.
- **Кожна зміна протоколу:** підняти рядок `event.registrar("7")` у `Network.java` і `mod_version`.
  У хоста й друга має бути той самий jar і лише один файл holomenus у `mods`, інакше друга відкидає
  з помилкою «channel holomenus:... missing».

## Середовище користувача
- Збірка: `D:\PrismLauncher\instances\OriTech Academy\minecraft\mods`. Там є jei 19.27.0.340,
  emi 1.1.22, oritech 1.0.0-rc2, ironchest, ftb-library/quests/teams, forgified-fabric-api, sodium, iris,
  modernfix, ImmediatelyFast, entityculling, MouseTweaks, clientsort, owo-lib, architectury, ferritecore.
  Також стоять `holomenus-0.6.0.jar` і зайвий `AtlasMapExtended-...jar.duplicate` (дубль, його варто
  прибрати).
- Ноутбук з RTX 3050 Ti.
- У друга були дубльовані jar-файли architectury.

## Архітектура (`src/main/java/io/github/horonet`; нижче частково описано стару 0.6–0.9, див. «Стан на 0.10.0»)
- `HoloMenus` реєструє мережу та конфіги (клієнтський і серверний). `HoloMenusClient` додає
  ConfigurationScreen.
- `Config`: Client — `enabled`, `arcRadius` 1.25, `maxArcDegrees` 100, `panelScale` 1/220,
  `panelHeight` 0.62, `panelOpacity` 0.55, `maxDistance` 32, `windows.reservedSideSpace` 80,
  `windows.pullIngredients` true. Server — `shareContainers`, `shareInventoryScreen` false,
  `hidePlayerInventorySlots` false, `sharePinnedWindows`, `updateInterval` 2, `pins.maxPins` 6,
  `pins.pinRange` 16, `pins.allowIngredientPull` true.
- **network/** (усі пакети через `StreamCodec.composite`, максимум 6 полів):
  - `SlotView(index,x,y,playerInv,transferable,stack)`
  - `MenuSnapshot(type,title,slots,burn,lit)`
  - `MenuViewPayload(entityId,open,snapshots)` — голограми
  - `PinViewPayload(pinId,open,snapshot)`
  - `ActiveStatePayload(pinnable,pinned,pinId,containerId)`, `NO_PIN=Long.MIN_VALUE`
  - `PinActionPayload`: `TOGGLE_ACTIVE`=0, `ACTIVATE`=1, `UNPIN`=2
  - `PinSlotPayload(pinId,slot,button,shift)`
  - `InventoryOpenPayload`
  - `PullRequestPayload(token,sets,List<List<ItemStack>>)`, `PullDonePayload(token,pins)`
- **server/MenuTracker** — уся серверна логіка.
  - Справжнє меню в гравця завжди лише одне. Закріплені вікна зберігають старі об'єкти меню, чиї слоти
    вказують на контейнери BlockEntity.
  - Активація: `blockState.useItemOn(EMPTY)` / `useWithoutItem`.
  - Міксин `ServerPlayerMixin` перехоплює `openMenu` (назва та блок). `RightClickBlock` запам'ятовує pos.
  - `update()` виявляє нове меню, оновлює закріплені вікна, будує список голограм і надсилає ActiveState.
  - `pinValid`: чанк завантажений, блок той самий, BlockEntity не видалено, відстань ≤ `pinRange`.
    Власна перевірка замість ванільного `stillValid`, який розриває зв'язок уже за ~8 блоків.
  - `isStoredInBlock`: контейнер є BlockEntity або CompoundContainer, але не Inventory.
  - `onPinSlot`: захист від флуду (8 кліків за тік).
  - `onPull`: рахує спершу інвентар і вхідні слоти відкритого вікна, потім добирає дефіцит із закріплених
    вікон у порядку закріплення, лише зі слотів `isPullSource` (без пічок, палива, виходів, варильних
    стійок), і завжди надсилає `PullDone`.
- **mixin/**
  - `AbstractContainerScreenMixin` малює наші вікна й невибрані вкладки до `renderBg`, а вибрану вкладку
    після. На час `renderBg` підставляє ширину й висоту екрана, бо CraftingScreen центрується за висотою.
  - `AbstractContainerScreenAccessor`: `leftPos`/`topPos`, `imageWidth`/`imageHeight`, `hoveredSlot`.
  - `MouseHandlerAccessor`.
  - Refmap не використовується (mojmap під час виконання).
- **client/**
  - `ScreenHandler` (~830 рядків): розкладка, анімація, малювання вкладок і вікон, шпилька, зони
    перетягування, підказки, миша, `exclusionAreas()`, золоте підсвічування `ClientPull.flash`.
  - `WindowLayout`: сітка, `MAIN`(0,0), `CELLS`, `fits`/`simulate`/`zones`, `TAB_W`=24, `TAB_H`=20,
    `TAB_STEP`=26.
  - `ClientPins`: стан закріплених вікон, `INVENTORY`=`Long.MIN_VALUE+1` як псевдовікно, `expectedPin`,
    `refresh()` за `containerId`.
  - `ClientPull`: `canCover`, `request`, `handleDone`, `flash`. Ідентифікує вікно через
    `player.containerMenu`, бо зверху може бути екран рецептів.
  - `PinnedWindow`, `Layout` (ванільні текстури або процедурна рамка), `PanelPainter`.
  - Голограми: `Sheet`/`Panel`/`PanelTexture` (FBO на кожне вікно) і `HoloRenderer`. Малюється в
    `RenderPlayerEvent.Post` на вигнутій смузі `entityTranslucentCull`, задня пластина з оберненим
    порядком обходу вершин.
  - `ClientEvents`.
- **compat/**
  - `HoloJeiPlugin`: зони виключення та обгортки `PullingTransferHandler` для верстака й трьох пічок.
    Через `Table.put` останній зареєстрований перемагає, а ванільний плагін JEI вантажиться першим.
  - `HoloEmiPlugin`: зони виключення.
  - `EmiPull.install()`: через рефлексію обгортає `StandardRecipeHandler` у
    `EmiRecipeFiller.handlers` у `PullingEmiHandler`. Викликається на `ScreenEvent.Init.Post`.

## Історія важливих виправлень (не повторювати старих помилок)
- Подія `BackgroundRendered` не спрацьовувала, а невидимі вікна в (0,0) з'їдали кліки й ламали ліву
  панель FTB. Тепер усе малюється міксином, а hit-test іде лише по намальованих прямокутниках.
- Інвентар зникав під час перемикання через гонку ActiveState. Виправлено зіставленням `containerId` і
  `expectedPin`.
- Предмети викидалися, коли їх брали із закріпленої скрині. Тепер відпускання скасовується після нашого
  натискання.
- Пічку не можна було відкрити з інвентаря. Виправлено правилом кліку з прапорцем `transferable`.
- Вкладки перескакували. Тепер порядок стабільний.
- Голограма показувала неправильну кількість вікон, коли першою відкривали скриню (`sentOnce` / повний
  стан).

## Наступні кроки
1. Зібрати 0.7.0 і перевірити в грі: закріпити скриню з дошками, відкрити верстак із порожнім
   інвентарем, натиснути заповнення в EMI (рецепт із дошками). Дошки мають з'явитися в сітці, а вкладка
   скрині — блимнути золотим. Повторити те саме з Shift (максимум).
2. Перевірити сумісність версій JEI API: проєкт компілюється проти 19.21, у грі стоїть 19.27.
3. Відомі обмеження:
   - для модових машин (Oritech, SlotItemHandler) немає прямого перенесення;
   - немає подвійного кліку й розтягування стака по слотах;
   - анімованих шкал модових GUI немає;
   - свою голограму в F5 не видно;
   - з Iris можливі відмінності у вигляді панелей.

## Стан на 0.7.1 (2026-12-01)
- Репозиторій: https://github.com/NagoDzima/HoroMenus (приватний, гілка `main`).
- 0.7.1 зібрано, але в грі ще НЕ перевірено. Протокол не змінювався (`registrar("7")`).
- Новий міксин `ClickedOutsideMixin` (hasClickedOutside у AbstractContainerScreen, InventoryScreen, CraftingScreen,
  AbstractFurnaceScreen, LoomScreen) замість скасування відпускання миші.
- Відкладено з рев'ю агентів (наступні версії):
  - тримати меню живим для активації на 8–16 блоків (зараз сервер відмовляє з повідомленням);
  - `containerId` у `PinSlotPayload` (зміна протоколу → "8");
  - `WindowLayout.build` назавжди змінює `CELLS`, якщо розкладка не влазить;
  - вкладки стоять у цільовій позиції, поки вікно ще їде (анімація);
  - відкрита книга рецептів ламає розкладку; `moveActive` зсуває всі віджети відносно;
  - `expectedPin` занадто широкий; стиснення трафіку снапшотів (без слотів інвентаря в пінах);
  - UX: показ ліміту шпильок і попередження про дальність на клієнті (потрібен maxPins/pinRange у пакеті),
    курсор-рука, одноразові підказки, «взято N × предмет» після JEI/EMI.

## Стан на 0.7.2 (2026-12-01)
- Голограма (`HoloRenderer`): ряди по `PER_ROW`=3 вікна, `MAX_ROWS`=2 у повному розмірі, далі масштаб
  `2/rows`; спільний радіус за найширшим рядом. Сервер ділиться до 12 вікнами (кодек `MenuViewPayload` — max 16).
- Тема «Вовчиця й прянощі» — лише ненав'язливі мотиви (без самого персонажа): `client/HarvestArt`
  (`textures/gui/apple_pin.png` на шпильці, `wheat_ear.png` на спалаху pull і в куті голограм),
  логотип `holomenus_logo.png` (logoFile у mods.toml). Арт — проєкт Pixelwright «Holo Menus - harvest theme»
  (prj_d3172e8a2a8c0dac), фінальний логотип — спрайт `logo_profile`.
- 0.7.2 у грі ще НЕ перевірена.

## Стан на 0.8.0 (2026-12-01)
- `WindowLayout` переписано: замість сітки `CELLS` — два доки `LEFT`/`RIGHT` (колонки зверху вниз) поруч із MAIN.
  `build()` не змінює вибір гравця (що не влазить — вкладка на цей кадр). Перетягування: `targetAt()` за x курсора
  (ліворуч / праворуч / на головному вікні чи рядку вкладок = вкладки), `Target(side, before)` — вставка перед вікном,
  `preview()` + `landed()` для живого перегляду й «немає місця», `apply()` на відпусканні.
- Workflow `.github/workflows/publish.yml` публікує на Modrinth (секрет `MODRINTH_TOKEN`, змінна `MODRINTH_PROJECT_ID`)
  кожну нову `mod_version` після пушу в main. Закомічено локально, ще НЕ запушено.
- 0.8.0 у грі ще НЕ перевірена.

## Стан на 0.9.0 (2026-12-01) — Віконний менеджер
- Пакет `manager/`: `HoloRegistry` (блок, item, BE, menu type), `WindowManagerBlock`, `WindowManagerBlockEntity`
  (links: pos/side/rank, revision), `ManagerMenu` (слоти всіх лінків через `LinkedHandler` = BlockCapabilityCache
  на `Capabilities.ItemHandler.BLOCK` + 36 слотів гравця; УСІ кліки по `ManagerSlot` обробляє `clicked()` через
  insert/extract — ванільний `set` у чужі сховища заборонено, `mayPlace` = false; кнопки: 0 = прив'язати, 99/100+n = фокус),
  `Linking` (режим під'єднання, промені частинок), `Binding` (прив'язка до E у persistent data гравця).
- Клієнт: `client/ManagerScreen` (своя розкладка: main + вкладки рядами по 6 + доки; слоти рухає `mixin/SlotAccessor`),
  `client/ClientBinding` (перехоплення E у `ClientEvents`, у креативі не перехоплює; відмова сервера → звичайний інвентар).
- Мережа: протокол "8"; `ManagerLayoutPayload`, `BoundManagerPayload`, `OpenBoundPayload` (в обидва боки).
- Шпилька лише для ванільних блоків (`pins.vanillaPinsOnly`); owo-lib екрани (`latePaint`) ScreenHandler не чіпає. `OwoMover` видалено.
- Ресурси: `textures/block/window_manager_side/top.png`, blockstate/model, recipe, loot_table, mineable/pickaxe.
- Рев'ю двох агентів (клієнт + сервер/дюпи) враховано. У грі 0.9.0 ще НЕ перевірена. Нічого не запушено
  (пуш у main одразу публікує на Modrinth).

## Стан на 0.10.0 (2026-12-04) — HoroNet
- **Перейменування:** мод = HoroNet, `mod_id=horonet`, пакет `io.github.horonet`, ресурси `assets/horonet`, `data/horonet`,
  `horonet.mixins.json`, логотип `horonet_logo.png`. Аліаси реєстрів `holomenus:window_manager` → `horonet:terminal`
  (блок, item, BE, menu) у `HoroRegistry.register`. Репозиторій GitHub: NagoDzima/HoroNet; Modrinth: проєкт 4go1vVyG
  (назва HoroNet). Протокол мережі `registrar("9")`.
- **Збірка:** Java більше не в PATH; збирати з `JAVA_HOME="C:\Program Files\Java\latest\jdk-21"`.
- **Пакет `lan/` (мережа):** `NetIndex` (позиції маршрутизаторів/ретрансляторів/DHCP/DNS по вимірах, `covering()`),
  `RouterBlockEntity` (власник, SSID, open/ACL, пристрої pos→Device{ip останній октет, host, include, terminal, storage,
  side/rank}; `scan()` кожні 40 тіків: куб покриття ±routerRadius + ланцюжок ретрансляторів ±repeaterRadius, DHCP/DNS у
  зоні, BE з `Capabilities.ItemHandler.BLOCK` у завантажених чанках; DHCP видає .10–.254; `revision` при зміні набору),
  `NetNodeBlockEntity` (ретранслятор/DHCP/DNS), `NetBlock` (ПКМ: маршрутизатор → налаштування, інші → статус; присід → огляд),
  `NetActions` (RouterActionPayload + перевірки, RouterSyncPayload), `NetView` (огляд мережі, NetworkViewPayload),
  `NetPull` (джерела для крафту = storage-пристрої з IP, підсумок NetworkItemsPayload).
- **Термінал** (`terminal/`): колишній Віконний менеджер. `ManagerMenu.open(player, terminalPos)` будує слоти з
  `router.terminalDevices()`; розкладка зберігається в маршрутизаторі; кнопки меню: 0 прив'язати до E, 1 налаштування мережі.
  Ручне під'єднання (`Linking`, `LinkSessionPayload`, `LinkHighlight`) видалено.
- **Клієнт:** `RouterScreen` (вкладки Пристрої/Доступ/Мережа), `ClientNet`, `NetworkView` (контури), `ClientPull` бере
  також підсумок мережі. `MenuTracker.onPull` після пінів викликає `pullFromNetwork`.
- **Конфіг сервера `network`:** routerRadius 12, repeaterRadius 10, maxRepeaters 8, maxDevices 128, terminalMaxDevices 16,
  openRange 32; `pins.vanillaPinsOnly`.

## Стан на 0.11.0 (2026-12-04)
- Посібник: `terminal/ManualItem` (item `horonet:manual`, рецепт книга + мідь, видається при першому вході —
  прапорець `horonet_manual_given` у persistent data), `client/manual/ManualScreen` (розворот книги, розділи з токенів:
  pN абзац, sN крок, cov/cov2 схема, legend, recipe:id; текст сам розкладається по сторінках), `ManualOpener`.
  Тексти: ключі `horonet.manual.<розділ>.<токен>` в uk_ua/en_us. Кнопка «?» в RouterScreen → розділ router.
- Анімації: анімовані текстури (`*.png.mcmeta`) router_side, dhcp_server_side, dns_server_side, repeater_side
  (згенеровані скриптом із базових кадрів); `NetBlock.animateTick` — частинки; RouterScreen — поява й анімовані
  перемикачі; ScreenHandler — підняття вкладок під курсором; ManagerScreen — «підскок» кнопок.


## Стан на 0.12.0 (2026-12-04)
- Причина «крафт з мережі не працює»: `PullingEmiHandler.getInventory` брав лише `pinnedStacks()`; тепер
  `ClientPull.extraStacks()` (піни + підсумок мережі). Кнопка «прив'язати до E» для крафту не потрібна.
- Справжнє налаштування: `RouterBlockEntity` має `subnet` (перевизначення), `dhcpIp`/`dnsIp`; `scan()` шукає сервер
  відповідного типу з такою власною адресою в зоні (`service()`), DHCP має бути `enabled` і роздає з пулу
  `poolStart..poolEnd`. Імена — записи DNS-сервера (`NetNodeBlockEntity.records`), `dnsName(ip)`.
  Екран сервера `client/ServiceScreen` + `lan/NetServices` (`ServiceSyncPayload`/`ServiceActionPayload`).
  RouterScreen: поля підмережа/DHCP/DNS + «Застосувати»; колонка імені лише для читання.
- Пакет `scenario/`: `ScenarioBlock` (POWERED, джерело сигналу 15), `ScenarioBlockEntity` (до 8 `ScenarioData`,
  тригери за фронтом, редстоун щотіку з ігноруванням власного сигналу, решта раз на 20 тіків; дії PULSE/ON/OFF/
  MOVE (extract/insert з поверненням)/MESSAGE), `ScenarioActions` (редагує власник мережі, без мережі — хто поставив).
  Пакети `ScenarioPayloads.Sync/Edit`, екран `client/ScenarioScreen`, розділ посібника `scenarios`.
- Протокол `registrar("10")`. 0.12.0 у грі ще НЕ перевірена.

## Стан на 0.13.0 (2026-12-04) — ручне налаштування мережі
- Протокол `registrar("11")`. Лише /24; пристрої зберігають останній октет, UI приймає повні адреси (`network/Ip`).
- Маршрутизатор: `subnet` ("" = не налаштовано) + `routerIp` (інтерфейс, SET_INTERFACE). Device: `dhcp`, `ip`,
  `gateway`, `dns`, `client` (термінал), `online` = налаштовано && include && ip && gateway==routerIp && без конфлікту.
  Сервери (`NetNodeBlockEntity`): `ip`, `enabled`, пул `poolStart/poolMax/poolGateway/poolDns`, `records`; кількох
  серверів може бути багато (`dhcpServers`/`dnsServers`), працює той, що налаштований і без конфлікту адреси.
- Ретранслятор приєднується лише до `link` (ставить власник через `RepeaterScreen`, ServiceActionPayload LINK/UNLINK).
- Клієнт: `IpConfigScreen` (DHCP/Static), `RouterScreen` (інтерфейс, «Усі → DHCP»), `ServiceScreen`, `RepeaterScreen`.
- Термінал має бути `onlineClient`; імена — через DNS із конфігурації терміналу (`label(d, viewer)`).
  Ванільні скрині — `DeviceSlot` на справжньому Container (сумісність MouseTweaks/clientsort/AbsoluteOrder),
  інше — `ManagerSlot` (IItemHandler); до 216 слотів на пристрій, прокрутка. Колесо над слотами віддається
  MouseTweaks/clientsort, якщо вони є.
- Причина невдалого pull — `NetPull.explain` в action bar. Корінь «не додається DNS»: три пакети підряд і flood guard.
- Старі світи мігрують: пристрої → DHCP, routerIp = 1, якщо була підмережа. 0.13.0 у грі ще НЕ перевірена.

## Стан на 0.14.0 (2026-12-07) — справжня мережа
- Дизайн-контракт: `docs/network-0.14.md`; команди: `docs/commands-0.14.md`; NBT синхронізації: `docs/sync-0.14.md`.
  Протокол `registrar("12")`. Пакет `lan/` видалено; нове — `net/` (модель, `config/`, `engine/` NetEngine,
  `cli/` інтерпретатори IOS/Windows, `device/` датчики/актуатори/сховище/Control/Remote/Telemetry).
- Усі зміни конфігурації йдуть командними рядками (`DeviceCommandPayload` → `Cli.exec`), GUI (`client/device/`,
  черга `Commander`) і Desktop ПК/планшета (`client/desktop/`) лише шлють команди; `::a; b` — пакет у scratch-сесії;
  `::open-rules` відкриває правила сценаріїв (`DeviceUi.OPEN_RULES`). `net/cli/Hooks` — місток CLI → `net/device`.
- Текстури/моделі генеруються `tools/textures/gen_textures.py` і `gen_assets.py`. Lang-фрагменти пакетів у `lang-src/`
  злиті в справжні lang-файли (джерело правди — тепер lang-файли).
- 0.14.0 у грі ще НЕ перевірена. 0.13.0 не запушено.

## Стан на 0.14.1 (2026-12-10)
- `client/TextFit` — спільне вміщення тексту: `clip` («…»), `draw` (обрізає й показує повний текст підказкою при наведенні),
  `drawCentered`/`drawShrunk` (кнопки, вкладки: стискання до 0.75, потім «…»), `hint` (підказка EditBox у межах поля).
  Пристрої: `Ui.Page.fit()` після побудови сторінки дає кожному `Label` місце до наступного віджета в рядку;
  `Pages.kv` переносить значення під довгий підпис. Посібник: заголовки, легенда й підписи схем переносяться,
  обкладинка зменшує логотип, зміст стискає/обрізає назви розділів.
- `client/ScreenKeys` — клавіша інвентаря закриває всі наші екрани (крім фокусу в полі/консолі); ManagerScreen — ванільно.
- Згадки стороннього симулятора мереж прибрано з текстів, коду й документації.
- Протокол не змінювався (`registrar("12")`). 0.14.1 у грі ще НЕ перевірена.

## Стан на 0.15.0 (2026-12-11) — ME-сховище й автокрафт
- Дизайн і «as built»: `docs/me-0.15.md` (розділи ME-1 / ME-2); команди й NBT — у `docs/commands-0.14.md`, `docs/sync-0.14.md`.
  Протокол `registrar("14")`, `mod_version` 0.15.0.
- **ME-1** (`me/`): `MeRegistry`, `MeGrid` (insert/extract simulate→commit), `MeWorld` (членство раз на 40 тіків),
  `MeCells` (SavedData комірок), `MeDeviceBlockEntity` (база ME-пристроїв), термінали (`MeTerminalMenu`, клієнт
  `client/me/MeTerminalScreen`), шини, `MeCli`, `MeHostLinks` (ПК/планшет → `me server`), `MeHooks` (місток до ME-2).
- **ME-2** (`me/craft/`): `PatternData` (компонент `horonet:pattern`), `Pattern`, `PatternEncoding` (чернетка + Encode),
  `PatternProviderBlockEntity`/`Menu`, `AssemblerBlockEntity`, `CraftingCpuBlockEntity` (тримає `CraftJob` з усіма
  предметами в NBT), `CraftPlanner` (ітеративний DFS, ліміти `me.planMaxWork`/`me.planTickBudget`), `CraftService`
  (реалізує `MeHooks.Crafting`: кеш craftables, черга планів, start/cancel, запити термінала), `CraftCli`, `CraftPayloads`,
  `CraftRegistry`, `CraftBlocks`. Клієнт: `client/me/craft/` (екрани кількості, плану, завдань, постачальника),
  `client/me/PatternPanel` (режим шаблонів у терміналі крафту), `client/device/CraftPages` (вкладка «Крафт» контролера,
  сторінки постачальника/збирача/процесора); JEI `MePatternHandler` (універсальний) + режим шаблонів у `MeTransferHandler`/`MeEmiHandler`.
- Повернення результатів обробки: процесор забирає очікувані предмети з машини перед постачальником або «привласнює»
  предмети цих видів, які шина імпорту поклала в сітку після відправлення (`MeGrid.claimImports`; вставлене гравцем не береться).
- Сценарії: дія 6 `A_ME_CRAFT`; тригери запасу приймають ME-контролер. Шина експорту `craft on` → `requestCraft`.
- Текстури/моделі/рецепти — генератори `tools/textures/`; lang — у справжніх файлах + копії `lang-src/me1.*`, `me2.*`.
- 0.15.0 у грі ще НЕ перевірена (зібрано без помилок). Не запушено.

## Стан на 0.16.0 (2026-12-11) — моделі блоків і дверцята
- Протокол `registrar("15")`, `mod_version` 0.16.0. Новий C2S `DeviceClosePayload(pos)`, який надсилає `DeviceScreen.removed()`.
- Моделі описано кубоїдами в `tools/textures/models16.py`. `gen_assets.py` генерує з них JSON моделей (parent
  `block/block`, cutout, auto-UV), blockstates (facing/open/powered), дисплей предметів, `net/DeviceLookData.java`
  (хітбокси й кріплення, вручну НЕ редагувати) і `branding/models/*.bbmodel`. Частини текстур генерує
  `gen_textures.py` (`models_all`, `m_*` — матеріали), застарілі текстури прибирає `prune()`.
  `preview_models.py` малює `branding/models/preview.png` (червоне — хітбокс).
- `net/DeviceLook`: Mount NONE / HORIZONTAL (`HORIZONTAL_FACING` до гравця) / ATTACH (`FACING` = грань, на яку
  клікнули; модель стоїть на підлозі) / FACING (`DirectionalDeviceBlock`). `NetDeviceBlock` бере look через ThreadLocal
  у `createBlockStateDefinition` і має noOcclusion, порожню occlusion, пропускає світло. Підкласи викликають
  `super.createBlockStateDefinition`, а default state задають через `defaultBlockState()`.
- Дверцята (`OPEN`): `net/Lids` рахує глядачів (`DeviceUi.open`, `MeDriveBlockEntity.use` / `MeDriveMenu.removed`,
  `DeviceClosePayload`) і щосекунди відкидає тих, хто вийшов, змінив вимір або відійшов далі ніж на 8 блоків. Під
  час зупинки сервера всі дверцята зачиняються. `onPlace` не позначає мережу брудною, коли змінюється стан того самого блока.
- ME-накопичувач: бокси на z = 1 під рамкою дверцят. `MeDriveRenderer`: світлодіоди на u 6/13, v 1+3r, на 1 px углиб.
- 0.16.0 у грі ще НЕ перевірена (зібрано без помилок). Не запушено.

## Стан на 0.16.1 (2026-12-11) — анімації
- Протокол не змінювався (`registrar("15")`), `mod_version` 0.16.1. У грі ще НЕ перевірено (зібрано без помилок).
- Анімовано: дверцята (`dhcp_server`, `dns_server`, `me_controller`, `me_crafting_cpu_*`, `me_drive`) і рука `me_assembler`.
- `models16.py`: `Door(boxes у закритому положенні, pivot=(x,z))` (петля на зовнішньому передньому ребрі, посередині товщини)
  і `Part(name, boxes, axis, travel)`. Генератор пише `<name>` (повна модель для предметів), `<name>_body` (її використовує
  blockstate для обох значень OPEN), `<name>_door`, `<name>_<part>` та `net/AnimData.java` (генерований: петлі й хід).
  Старі `_open` моделі видаляє `prune_models()` у `gen_assets.py`. `preview_models.py doors` малює `branding/models/preview_doors.png`
  і перевіряє, що двері не заходять у корпус (0..95 градусів).
- `client/DoorRenderer<T>`: стан анімації в полях `doorProgress/doorClock` BE (перший кадр без програвання), кут = ease-out * 95
  градусів, модель через `ModelEvent.RegisterAdditional` + `ModelResourceLocation.standalone`, `renderModel` у `Sheets.cutoutBlockSheet()`,
  bounding box +1 блок. Один тип BE має один рендерер: DEVICE_BE (спільний з комутатором тощо; без OPEN виходить одразу),
  CONTROLLER_BE, CPU_BE; накопичувач викликає `DoorRenderer.draw` зсередини `MeDriveRenderer` (там же LED, тепер у системі
  координат blockstate, тож вертикальні накопичувачі теж працюють). `AssemblerRenderer` рухає `me_assembler_arm` синусом, коли
  `AssemblerBlockEntity.working()` (прапорець іде в `getUpdateTag`/`getUpdatePacket`, `sendBlockUpdated` лише при зміні).
- Нова анімована частина: додай `Part` у `models16.py`, запусти `gen_assets.py`, зареєструй рендерер на типі BE в `MeClient.register`
  (модель підхопиться з `AnimData.PARTS`), синхронізуй стан через update tag.

## Стан на 0.17.0 (2026-12-12) — джгути кабелів (фаза A з `docs/rack-0.17.md`)
- Протокол `registrar("16")`, `mod_version` 0.17.0 (фази A і B разом, окремо не випускались). У грі ще НЕ перевірена.
- `net/CableBlockEntity`: `EnumMap<DyeColor, маска сторін>` + `plugs` (яка нитка ввімкнена в пристрій з кожного боку).
  Властивості blockstate `color` і 6 сторін лишені: це дані старих кабелів. BE, створений зі стану (конструктор), і є
  міграцією; усі читачі йдуть через `CableBlock.strands` / `plug` (запасний варіант — стан). НЕ прибирати ці властивості.
- `net/CableGeometry` — спільні кубоїди для моделі, хітбокса й вибору нитки (одна нитка — товстий кабель 4x4, у джгуті
  1 px у власному слоті за кольором, латинський квадрат). Рукав до пристрою тягнеться до `DeviceLook`-бокса, зі штекером.
- `client/CableModel` (`IDynamicBakedModel`, `ModelEvent.ModifyBakingResult`) замінив multipart-моделі кабелю.
- `net/CableItem`: присід + ПКМ кабелем по кабелю (або встановлення в клітинку з кабелем) додає нитку; звичайний ПКМ
  по кабелю ставить поруч, як раніше.
- `engine/CableScan`: обхід за (позиція, колір); пристрій бачить лише ввімкнену нитку.

### Фаза B — серверна шафа
- `net/cabinet/`: `CabinetBlock` (FACING, OPEN), `CabinetBlockEntity` (4 полиці, патч-корди, аплінки), `CabinetLayout`
  (порти й полиці; числа генеруються в `CabinetLayoutData` з `models16.CABINET`), `Patching` (вибір порту 30 с).
- Пристрій у шафі = справжній `NetDeviceBlockEntity`, якого немає у світі (`mount(cabinet, slot)`). Адреса пристрою
  скрізь (pos, slot), slot = -1 для блока; ключ `b<pos>[:slot]`. Не вигадувати фальшиві BlockPos. `DeviceIndex` тримає
  шафи окремо; `Dev.blockPos` = null для пристроїв шафи.
- Дані їдуть з предметом (router, switch, DHCP, DNS): у компоненті `horonet:device` лише `id`, `kind`, `hostname`;
  повні дані з паролями й PSK — серверна SavedData `horonet_devices` (`net/DeviceStore`). Встановлення / розміщення
  забирає запис, копія предмета — чистий пристрій. НЕ класти секрети в компоненти предметів чи update tag.
- Права: крім власника шафи, виймати пристрій і чіпати порти полиці може лише той, хто може його налаштовувати
  (`canConfigure`: власник пристрою або введений консольний пароль); аплінки — лише власник шафи.
- MAC: `DeviceIndex.claimMac` / `NetDeviceBlockEntity.claimMac()` (onLoad, встановлення, відновлення) — дубль серед
  завантажених пристроїв отримує новий MAC.
- Патч-корд дійсний лише коли в партнера той самий `uid` шафи й зворотний корд. Шафа `Clearable` (щоб /clone move не
  дублював пристрої).
- `engine/CableScan`: вузли Strand(pos, колір) і Jack(шафа, порт); аплінк пропускає сигнал лише коли в нього ввімкнено корд.
- `getShape`, що читає світ або BE, небезпечний для потоку освітлення: `CableBlock` перевизначає `getLightBlock` тощо
  (без цього збереження світу з кабелями могло зависнути).
- Перевірено тимчасовим GameTest (hit -> порт для 4 напрямків, корди, лінки, предмет із даними, збереження). Рендер
  кордів, підсвічування й дверцята в грі не перевірені.

### Кріплення на стіну й стелю (0.17, протокол не змінювався)
- `DeviceLook.Mount.FACE` (router, switch, access_point, relay): `HORIZONTAL_FACING` + `ATTACH_FACE` (за замовчуванням
  floor, тому старі blockstate не змінюються). Wall: facing від стіни; floor/ceiling: передом до гравця.
- Таблиця поворотів — `models16.orientations()`; `DeviceLook.rotation` її повторює, змінювати разом.
  `Model(wall=(boxes, hit), ceiling=...)` — власна модель (`<block>_wall` / `_ceiling`, тільки поворот по Y), коли
  простий поворот виглядає погано; `moved()` зберігає UV. ATTACH: власні моделі мають repeater, rain_sensor,
  temperature_sensor. Опора не потрібна (блок не випадає).
- Перевірка: `preview_models.py mounts [блоки]` → `branding/models/preview_mounts.png`.

## Стан на 0.17.1 (2026-12-15) — патч-корд, нитки 2x2, автомаршрут
- Патч-корд (`client/PatchCord`, `CabinetRenderer`): тонка жилка 1x1 px (SIDES=4, пласкі нормалі), штекер темний 1 px завдовжки,
  вихід із порту ~1 px прямо, далі ермітова крива + провисання `sin^1.5` (глибина `min(0.8, 0.07+0.11*довжина)`), не нижче
  підлоги клітинки, `keepOut` від тіл шаф; колір аплінка приглушений (`muted`), нейтральний 0x4B5058. Перегляд:
  `python tools/textures/preview_cords.py` -> `branding/models/preview_cords.png` (дзеркало Java, правити разом).
- Протокол не змінювався (`registrar("16")`), `mod_version` 0.17.1. У грі ще НЕ перевірено (рендер корда й виділення в світі
  не бачені; логіку перевірено тимчасовим headless-тестом, видаленим перед комітом).
- Нитки: кожна 2x2 px. Лінії розкладки (`net/CableLayoutData.java`) ГЕНЕРУЮТЬСЯ `tools/textures/cable_layout.py`
  (`python tools/textures/cable_layout.py`), вручну не правити. Серцевина джгута 8x8 (4..12), по доріжці на колір (латинський
  квадрат, спільних доріжок на жодній осі нема), товщина `0.99 - 0.008*ord`, щоб грані перехресних ниток не лежали в одній
  площині. Перпендикулярні руки різних ниток у серцевині все ж перетинаються об'ємом (повністю без перетинів 16 ниток у 4x4x4
  не вмістити). Одиночна нитка по центру (7..9); її ХІТБОКС 4x4 (`CableGeometry.build(.., hitbox=true)`). Штекер один для всіх:
  3x3, довжина 2. Штекер корда не ширший за 2 px (порти полиці стоять через 2.2 px). Вибір нитки: промінь від ока через точку влучання (`strandAt(parts, hit, face, eye)`), запасний варіант —
  найближчий бокс зі зсувом на 0.3 px досередини. Текстури `cable_*.png` — однорідні з легким зерном.
  Перевірка колізій і вигляду: `python tools/textures/preview_cables.py` -> `branding/models/preview_cables.png`
  (дзеркало `CableGeometry` на Python: правити обидва разом; друкує PROBLEMS, якщо грані різних кольорів копланарні).
- Стик одиночної нитки (центр 8) із джгутом: одиночна нитка в блоці сама «зсувається» (`CableGeometry.jog`, на 4 px від центра)
  у доріжку свого кольору з боку, де сусід — джгут (`bundleSides`, частина `ShapeKey`/`PARTS`). `preview_cables.py` перевіряє,
  що на спільній грані двох блоків руки збігаються (<0.2 px) для single/bundle/corner-пар.
- Кладення: `CableBlock.getStateForPlacement` бере колір (клік по кабелю = обрана нитка; біля вільних кінців одного кольору =
  цей колір; інакше сірий). Нитка додається лише присідом (`CableRouting.allowStrand`: раз за клік, повтор утриманої кнопки
  ігнорується); непрісідний клік у клітинку, де вже є кабель, нічого не робить.
- `net/CableRouting` (серверний, без пакетів): ПКМ кабелем по порту пристрою (`NetDeviceBlock.useItemOn`) чи по задній стінці
  шафи (`CabinetBlock.useItemOn`) вибирає початок (30 с, на гравця), другий клік по порту або по кабелі-кінці (<=1 зв'язок,
  `CableItem.useOn`) прокладає. `Search` = A* по (клітинка, напрям), кут +0.4, перетин кабелю з іншими нитками +1.5, ліміт 30000
  вузлів і коробка +-8 навколо кінців. Новий колір має не торкатися жодного порту (крім двох кінцевих) і жодної нитки того ж
  кольору (крім цілі): це гарантує, що `CableBlockEntity.refresh` не зробить зайвих з'єднань. Колір: перший відсутній у
  коробці (сірий першим) або колір цілі. Довжина <= `maxCableLength` (з довжиною існуючого сегмента цілі). Укладання атомарне
  з відкатом; вартість = 1 кабель на клітинку (у креативі 0), рахується по всьому інвентарю. Скасування: `CableItem.use` (присід у повітря).
  Старту з кабелю-кінця немає: звичайний клік по кабелю ставить наступний кабель.
- `client/PatchCord`: меш корда (штекери RJ45 + восьмикутна жилка 2 px, паралельний транспорт кадру, провисання `sin^2`, кожне
  обличчя з перевіркою напрямку обходу, корд не нижче підлоги шафи), кеш за `PatchCord.Key` у `CabinetRenderer.MESHES` (LRU 256), світло оновлюється раз на
  10 тіків. `getRenderBoundingBox` +1.6 блока.

## Стан на 0.18.0 (2026-12-15) — вільні дроти
- Дизайн: `docs/wires-0.18.md` (розділ «As built»); NBT — `docs/sync-0.14.md`. Протокол `registrar("17")`, `mod_version` 0.18.0.
  У грі ще НЕ перевірена (рендер дротів, підсвічування, ввід на клієнті не бачені; логіку перевірено тимчасовим GameTest,
  видаленим перед комітом: у GameTest чанки не «завантажені», тому `onLoad` BE викликали вручну).
- `net/wire/`: `Wire` (uuid, власник, колір, `paid`, кінці `WireEnd`, точки в 1/16 блока), `WireStore` у BE пристрою/шафи
  (`WireHolder`), `WireIndex` (uuid -> позиції, перевірка кожні 40 тіків: запис має бути однаковий на обох кінцях, інакше
  мовчки відкидається без повернення предметів), `Ports.occupied` (один порт = кабель АБО патч-корд АБО дріт; у хоста одна
  карта на всі грані), `WireRules` (відрізок не проходить крізь колізії), `Wires` (створення/зняття/чернетка, права
  `canConfigure` на обох кінцях, повернення рівно `paid`), `WireItem` (16 кольорів, `horonet:wire_<колір>`, рецепти й тег
  `horonet:wires` — генератор `tools/textures/gen_wires.py`).
- Керування: ПКМ по порту починає, присід + ПКМ по будь-якій грані ставить ріг (1/16, +1/16 від поверхні, до 16), ПКМ по
  другому порту завершує; присід + ПКМ у повітря скасовує (30 с, чернетка очищається на клієнті порожнім `WireDraft`).
  Зняття: присід + ПКМ порожніми руками по дроту (`WireRemove(uuid, segment)`).
- Клієнт: `WireCache` + `WireMesh` + `WireClient`: малюється в `RenderLevelStageEvent` (AFTER_BLOCK_ENTITIES, власний
  `endBatch`), НЕ в рендерерах BE. Меш: тюбінг 2x2 px зі зістикованими кутами (відбиття зміщень площиною міттера),
  штекер темний. Дзеркало на Python: `tools/textures/preview_wires.py` -> `branding/models/preview_wires.png`.
- Пристрої, що тримають дані дротів: `getUpdateTag` завжди містить маркер `wv`, бо порожній пакет BE ігнорується.
- `CableScan.wires`: дріт = ребро між двома `PortRef`, довжина = `ceil(довжина)`, враховується в ліміті.

