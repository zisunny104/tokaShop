# tokaShop

Nukkit 商店插件：圖示視窗、告示牌（`buy` 購買、`sell` 回收、`item` 物品管理，由本插件向 tokaSigns 註冊）、消費稅，以及舊商店條碼的相容。

`tokashop.use` 控制查價與交易，`tokashop.stall` 控制自己的攤位，`tokashop.admin` 控制商品管理。選單依權限顯示；管理權限不會自動開放交易。確認後若商品規格、價格或購買稅率已變更，會取消交易並要求重新選擇。

- 商品目錄 `src/main/resources/catalogue.json`：6 類別、14 區段，同一物品的顏色、木種、氧化程度合為一個家族；每個品項有層級、每組數量與每組的買賣價。價格 -1 表示該方向關閉。
- 內建定價以整數計算，個位數只用 0、3、7、9。買入按比例無條件進位，回收無條件捨去。回收價上限以零稅率檢查，涵蓋核心配方中的合成、切石、燒製、鍛造、釀造，以及稽核程式列出的方塊轉換。生物掉落、農作、其他插件的自訂配方和伺服器自行覆寫的價格須另行核對。
- 商品代碼只有字母與數字，例如 `A1001`（A 類別、1 區段、流水號 001），由匯出工具固定，新增品項只會接在後面，舊代碼不變。
- 目錄只開放核心認得的物品：啟動時逐一檢查每個品項，核心不認得的會被關閉（買賣價都視為 -1），數量記在後台，品項代碼一行一個列在資料夾的 `unknown-items.txt`；全部都認得時該檔案不存在。
- 個別調整寫在資料夾的 `overrides.yml`（價格、名稱、停用）；名稱預設取伺服器語言的原版名稱。
- 消費稅：視窗購買預設 5%，告示牌 0%，稅金存入 tokaRegions 的主公有帳戶。
- 個人商店（攤位）：玩家從背包存貨、定每個價格，庫存存在插件的資料庫（tokaStorage），貨款直接進店主帳戶，店主可離線。用告示牌（第一行 `[stall]`、第二行攤位名稱，有 tokaLand 時只能放在自己擁有或承租的領地）或 `/shop visit <攤位>` 進入，店主用 `/shop my` 管理，管理員用 `/shop stall list|close|open|remove`。設定在 `config.yml` 的 `stall`，說明見 [個人商店說明](docs/PLAYER-SHOPS.md)。

可用 `python tools/audit_prices.py Nukkit.jar src/main/resources/catalogue.json` 重跑配方稽核。若有用核心查出的物品別名對照，可用 `--probe` 納入稽核，格式為每列 `SHOP_ITEM<Tab>物品 ID<Tab>metadata<Tab>核心 ID:metadata<Tab>最大堆疊量`。

## 告示牌

需要 tokaSigns。第一行寫類型、第二行寫商品代碼，第三、四行留空；建立權限為 `tokaSigns.type.<類型>`（預設 OP）。

| 第一行 | 第二行 | 點擊 |
| --- | --- | --- |
| `buy`（或 `b`） | 商品代碼 | 購買一組 |
| `sell`（或 `s`） | 商品代碼 | 賣出一組 |
| `item` | 留空 | 開啟商店視窗 |

## NPC 按鈕

有 tokaNPC 時，角色包的按鈕可使用以下動作；沒有 tokaNPC 時不受影響。

| 動作 | 參數 | 作用 |
| --- | --- | --- |
| `shop.open` | | 開啟商店視窗，需 `tokashop.use` |
| `shop.stall` | `stall`（攤位名稱） | 同 `/shop visit`，需 `tokashop.use`；開自己的攤位另需 `tokashop.stall` |

## 權限與確認

| 權限 | 可用功能 |
| --- | --- |
| `tokashop.use` | 查價、系統商店買賣及購買攤位商品 |
| `tokashop.stall` | 建立、管理自己的攤位與庫存 |
| `tokashop.stall.anywhere` | 沒有 tokaLand 時，可在任何地方放攤位告示牌（預設 OP） |
| `tokashop.admin` | 管理商品、價格及攤位狀態 |

僅有管理或攤位權限時，主選單只顯示相應入口。提交時重新確認權限；商品管理資料已變更時，需重新開啟編輯。

## 指令

| 指令 | 說明 |
| --- | --- |
| `/shop` | 顯示插件簡介與入口 |
| `/shop menu` | 開啟商店視窗 |
| `/shop buy\|sell <代碼> [個數]` | 購買、賣出，不寫個數就是一組 |
| `/shop price <代碼>` | 查詢價格 |
| `/shop my`、`/shop visit <攤位>` | 管理自己的攤位、逛攤位 |
| `/shop stall list\|close\|open\|remove [攤位]` | 管理攤位（管理員） |
| `/shop help [頁碼]` | 完整指令說明 |
| `/shop admin` | 開啟商店管理視窗（管理員） |
| `/shop set <代碼> <買價> <賣價>` | 設定每組價格，-1 為關閉那一邊（管理員） |
| `/shop enable\|disable <代碼>` | 開放、停用品項（管理員） |
| `/shop status`、`/shop reload` | 查看狀態、重讀設定（管理員） |

## 設定與資料

`config.yml` 管理貨幣、稅率、視窗與攤位儲存；品項覆寫放在 `overrides.yml`。攤位資料位於 `storage.directory`，預設為 `stalls/`，更新前請連同設定與價格覆寫一起備份。切換儲存後端需另外搬遷資料。

交易由 tokaEconomy 處理；個人攤位儲存無法開啟時，只停用攤位功能。商品目錄無法載入時才會停止整個插件。

## 依賴

### 必要

| 項目 | 用途 |
| --- | --- |
| Nukkit | 伺服器核心 |

### 選用

| 項目 | 用途 |
| --- | --- |
| tokaEconomy | 交易付款與貨款結算；服務未就緒時拒絕交易 |
| tokaDisplay | 交易的頂端提示 |
| tokaLand | 攤位只能放在自己的領地 |
| tokaNPC | NPC 按鈕開啟商店與攤位 |
| tokaRegions | 消費稅存入公有帳戶 |
| tokaSigns | 商店告示牌 |

jar 內已包含，不需另外安裝：tokaStorage（GPL-3.0）、tokaI18n（GPL-3.0）、Gson（Apache-2.0）、SnakeYAML（Apache-2.0）、SQLite JDBC（Apache-2.0）、SLF4J（MIT）。

Java 版本見 `pom.xml`。建置：`build.ps1`。

## 授權

以 [GNU General Public License v3.0](LICENSE) 授權。

Copyright © zisunny104 與貢獻者。

`/shop admin` 開啟管理選單，可進入「商品與價格」或「攤位管理」。攤位清單可搜尋名稱與店主、分頁查看，並提供停用、解除停用及移除空攤位。移除需確認，送出時會再次檢查庫存與待結算款項；介面不提供強制移除。


## 指令入口

`/shop` 顯示插件簡介與可用入口，`/shop help` 查看完整指令說明。
`/shop menu` 開啟一般視窗，依原有功能權限提供操作。
`/shop admin` 開啟管理視窗，需具備對應管理權限。
後台使用文字指令；視窗需在遊戲內開啟。

更新插件後，`config.yml` 會自動補上新的選項並保留原本的值，舊檔另存為 `config.yml.bak`。
