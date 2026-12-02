# AliExpress Find Similar / Image Search integration notes

Target: `SmartCookieWeb`, branch `dev`.

This document records the verified Android 8.180.1 findings and the implementation boundary. It is intentionally explicit about unknown protocol details so the browser does not display fabricated products.

## Verified Find Similar entry flow

- The product-detail SKU panel selects a `GalaxySKUPropertyValue` for which `hasImage()` is true.
- In `AISkuPanelFragment.j3()`, the APK scans `GalaxySKUPropertyValue[]` and selects the first non-null entry whose `hasImage()` is true, then takes its `getImgPath()`. It calls the singleton `t70.c.a.b(productJson, selectedSkuInfo, imgPath)` to build `FindSimilarRouteParams`; if the result has no SKU ID, it fills it from `GalaxySKUInfo` via `t.b(...)`, and if stock is missing it fills stock from the SKU view model (`T2().d()`).
- The image path is read from that SKU property (`imgPath`).
- The app builds the popup route through the singleton method `t70.c.a.c(params)`. The companion method `t70.c.a.a(params)` creates the navigation `Bundle`.
- The route is `https://m.aliexpress.com/imagesearch/similarpop.html`.
- Observed route arguments include `isSimilarPage=true`, `subScenario=skuOutOfStock`, `skuId`, `osf`, and `image`; `sourceType` is optional.
- `osf` is `app_pdp_sold_out` when stock is below one and `app_pdp_buy_limit` otherwise.
- The browser route builder does not classify missing stock as sold out; only an explicitly known stock value below one selects `app_pdp_sold_out`.
- `DetailStoreRcmdManager` uses `similarData.subScenario=slide_find_similar` for its separate recommendation flow.

The browser helper is injected only on AliExpress item pages. It collects candidate product images and first checks for a SKU identifier on the selected image's own DOM branch. It can also inspect inline JSON / known product globals for `selectSkuPriceCo.{skuId,skuStock,previewImgUrl}`, but accepts that SKU only when its preview image matches the selected image. It does not guess a SKU from an unrelated page-level selection.

## Verified ImageSearch activity and request metadata

- Activity: `ImageSearchSimilarV3Activity`.
- Package: `com.aliexpress.module.imagesearchv2`.
- Page: `ImageSearchSimilar`.
- SPM_B: `imagesearchsimilar`.
- Route: `/imageSearch/similar.html`.
- Intent extras include `imageSearchSimilarBean` / `imageSearchSimilarObject`.
- MTop API: `mtop.relationrecommend.aliexpressrecommend.recommend`.
- API version: `1.0`.
- Tag: `AeRecommend`.
- Method: POST; session required; ecode not required.
- Data source page size: 10.
- Verified request data-source parameters include `searchBizScene=imageSearch`, `style=gallery`, `isAENSearch=true`, `supportNJ=true`, `clientType=android`, locale, page and pageSize.
- The data source also populates logged-in user identifiers, `utd_id`, `ttid`, device ID, app version, shipping/location/currency/language values and conditional stream state.
- Route extras include `osf`, `image`, `productId`, `skuId`, `subScenario`, `page=1`, `isNewImageSearch=true`, and `isSimilarPage=true`.

Important: `appId=19587` appears in missing-parameter telemetry. It is not verified as the API's appId and must not be used as one.

## Result and pagination model

- The response parser reads a JSON root/body and page information, preferring the named `mods` branch before a guarded fallback scan so unrelated filter/metadata arrays are less likely to be mistaken for result cells.
- `productV3` items whose `tItemType` begins with `nj_` are normalized to `nt_js_cell`; original item type and pageInfoExtra are retained in the app.
- AHE conversion types observed: `nt_js_cell` to `AHEListBean`, `ahe_mods` to `AHEModsBean`, `ahe_common_mods` to `CommonAHEModsBean`, and `nt_rapid_filters` to `ImageSearchRapidFilterBean`.
- `pageInfo.finished` is the pagination completion signal; do not conflate it with the independent `cb.a.r()` flag.
- `cb.a.v()` is `isNew`; `cb.a.u()` is `isCache`.
- The data source page size is 10. Stream IDs are conditionally reused for later non-cached pages.
- `ImageSearchSimilarBeanV3` exposes productId, skuId, image, title, evaluation, trade, p4p, prices, trace, union and shopNow.
- Product header click routing differs when a union payload exists. Sponsored cards carry their own clickUrl and must not receive a fabricated one.

## AHE rendering pipeline

Observed app components and flow:

1. `AHEListBean` retains type/itemType/cardType/item_id, model/template, pageInfoExtra, productId, p4p, displayStyle, originItemType and imageSearchRealPos.
2. `ImageSearchAHEViewHolder` reads productId and trace/algo_pvid and marks p4p cards as ads.
3. `v8.b.d()` builds the AHE payload with __nxType__, model, status and storage.
4. Status includes dimensions, page number, layout style, index, keyword, bucket, template type, pageInfo, pageName, hubbleInfo, SPM values, sequence/position and wishlist state.
5. `BaseAHEViewHolder` builds initialization JSON and delegates rendering/routing to AHEEngine.
6. `AHEEngine` attaches the template item and JSON to runtime context and creates the widget tree.
7. `l0` loads cached or remote template packages. `main.ahe` begins with the three-byte `AHE` magic.
8. The binary reader uses big-endian primitive reads. `q5/b.java` exposes byte, short, int, long, double, position/offset and byte-array operations.
9. `p5/a` creates widgets by numeric ID through the widget registry, then applies typed attributes.
10. `AHERuntimeContext` maintains separate widget, data-parser and event-handler registries.
11. Template data type 0 is a constant; type 1 resolves an expression ID from the runtime expression registry.
12. Expression path lookup traverses JSON objects and arrays using dot/bracket path tokens.

### Verified binary parser call chain

- `l0.j(AHERuntimeContext)` loads/caches the template tree. `p5.c.a()` reads `packageInfo.f15033a` (`main.ahe`) through the template package loader and passes the bytes to `p5.a.c()`.
- `p5.a.b()` reads each numeric widget ID, resolves it through `l4.c.a(id, runtimeContext)`, builds the widget, then dispatches typed attributes to `setIntAttribute`, `setLongAttribute`, `setStringAttribute`, `setDoubleAttribute`, `setListAttribute` or `setMapAttribute`.
- Widget, data-parser and event-handler lookup are separate registries: `l4.c`, `l4.a` and `l4.b`. Widget resolution can consult runtime caches, `j.l()`, or `AHERuntimeContext.c0()` / `g0.f5136f` (widget ID to Java class), then reflection.
- Confirmed primitive operations in `q5/b.java`: `d()` byte, `h()` 16-bit, `f()` 32-bit, `g()` 64-bit, `e()` double, `i(position)`, `j(offset)` and `k(bytes)`; multi-byte numeric reads are big-endian.


The exact binary section order and section lengths/counts, string encoding, numeric attribute IDs, full expression-node layout, `EnumMap` keys and additional registered widget IDs were **not** recovered. The repository's `AheBinaryReader` is therefore only a bounds-checked primitive reader, and `AheRuntime` is only a partial typed runtime model; neither is a complete `main.ahe` decoder or renderer.

### Confirmed widget IDs

The decompiled `f4/d.java` registers `AHEImageWidgetNode$Builder` under:

- `7700670404894374791`
- `8840950490744612256`

Other widget class names observed include AHETextViewWidgetNode, AHEFastTextWidgetNode, AHELinearLayoutWidgetNode, AHERecyclerLayout and AHERichTextWidgetNode. Their numeric IDs and their per-attribute numeric IDs are not yet confirmed in this repository.

## Current code in SmartCookieWeb

- `imagesearch/AliExpressImageSearchCore.kt`: verified API constants, request parameter descriptors, signed MTop form encoder (signature/appKey supplied externally), nested response envelope parsing, product bean adapter, paging-state rules, AHE render payload envelope and confirmed image widget IDs.
- `search/FindSimilarRoute.kt`: existing shared popup route builder, now with strict SKU/image validation and stock-to-OSF mapping.
- `imagesearch/AheBinaryReader.kt`: bounds-checked big-endian primitive reader and AHE magic validation.
- `imagesearch/AheRuntime.kt`: typed attributes, widget runtime records, known image widget factory, runtime registries, template-data modes and JSON path traversal.
- `view/SmartCookieWebClient.kt`: AliExpress-only Find Similar helper and selected-image/SKU safety checks.
- `.github/workflows/android-debug-build.yml`: unsigned debug build verification on changes to the app and Gradle configuration.
- Gradle versions plugin removed because it was unused and unavailable from the configured repositories; debug signing configuration no longer fails when no release keystore is present.
- `html/homepage.html`: product-link parsing, share-link support and hand-off to the product page.

## Remaining work — not yet implemented

1. Obtain the exact authenticated MTop gateway URL, appKey/signature generation, required cookies and headers from the live app session. The appId telemetry value must not be substituted.
2. Implement image upload or the exact remote image URL acquisition path. A local file is not equivalent to the app's SKU image URL.
3. Complete the exact AHE binary record grammar, all widget IDs and typed attribute-ID mappings.
4. Implement template download/cache and `main.ahe` decoding end-to-end.
5. Implement the full AHE expression evaluator, slot binding, event handlers and widget rendering.
6. Bind the authenticated MTop transport to the browser's session and the image-search UI.
7. Render real products, prices, ratings, ads, rapid filters and pagination from actual responses.
8. Test against real AliExpress product pages and authenticated responses, then run Android build and regression tests.

Until those steps are completed, the code must report unavailable session/signature/image-upload data instead of inventing a successful search result.

## Additional WebView integration review (2026-12-02)

A source-level review of `SmartCookieWebClient.onPageFinished()` and the injected helper found an important lifecycle edge case:

- The helper is injected only after a completed page load, only for AliExpress item URLs, and only while the browser's JavaScript preference is enabled. The integration must not silently override that user preference.
- The panel previously treated the existence of its DOM node as proof that it belonged to the current product. If the WebView completed navigation to another item while retaining the document/panel, the old image/SKU choices could remain visible.
- The panel now records the exact page URL in `data-page-url`. On a later helper injection, it reuses the panel only for that same URL; otherwise it removes the old panel and its dedicated style element before rebuilding.
- This fixes stale-panel reuse when `onPageFinished()` runs for the new item. It does **not** yet prove support for AliExpress single-page navigation that changes history state without a page-finished callback. That behavior still needs a live-device test before adding history hooks.

- Some product-page globals may wrap their detail object as a JSON string. The helper now parses only bounded strings that begin with a JSON object or array, without evaluating page scripts; malformed or oversized values are ignored.
- Lazy-loaded product images can expose a transparent `data:` placeholder in `src` or `currentSrc` while the actual image URL is stored in a `data-*` attribute. The helper now tries the known AliExpress lazy-image attributes instead of stopping at the placeholder, and skips a known tiny loaded placeholder.
- Image-to-SKU URL matching now normalizes the host name but preserves the URL path's original case. URL paths can be case-sensitive; lowercasing the whole path could incorrectly equate different image resources. Query strings are still ignored for matching resized variants of the same path.
- `SkuUnavailableFindSimilarDialogFragment` stores the route object as `arg_route_params`. Its action calls `t70.c.a.a(params)` to create the navigation `Bundle`, selecting `recommendParam4SoldOut` when stock is below one or `recommendParam4PurchaseLimitation` otherwise, and `t70.c.a.c(params)` to build the popup URL. These recommendation maps are separate from the observed popup URL query string.
- The selected SKU remains deliberately strict: an image is not enough by itself. The helper must find a valid SKU ID, and the product-detail JSON fallback accepts a SKU only when its `previewImgUrl` matches the chosen image. Missing stock is not treated as proof of sold-out status.
- Opening the verified mobile route in the browser does not transfer the AliExpress Android app's authenticated session. The WebView must already have the required AliExpress cookies, or the route may ask the user to sign in.

These are integration/lifecycle findings, not evidence that the authenticated MTop search API or AHE renderer is complete.

## Requester call-chain detail recovered from prior DEX review

- `ImageSearchV3Presenter.C` is an `eb.d` instance; `eb.d` is `ImageSearchRequester`, extending `u9.a<..., cb.a>` (source observed under `output/classes1/sources/eb/d.java`).
- `eb.d.f()` lazily creates `ImageSearchDataSourceV3` (`presenter.b`) using the search-view adapter, page and presenter state.
- `eb.d.k(key, value, ...)` mutates the data source with `Q(key,value)` / `Z(key)` and dispatches through inherited `c(callback, true, true, false)`. `l()` handles `sortType` / `sortOrder`; `m()` and `n()` also dispatch through the inherited method.
- `eb.d.g()` parses the response through `f().i()` into `cb.a` and forwards the result to the presenter.
- The inherited `u9.a.c()` implementation and its MTop/GDM transport call chain were not yet recovered. Therefore the currently recorded API name and request data-source parameters do not by themselves prove the final gateway URL, appKey, signature, headers or exact request envelope.


## Find Similar button and JavaScript parser correction (2026-12-02)

- The WebView helper's injected JavaScript is stored in a Kotlin raw triple-quoted string. Regex literals inside that raw string must use JavaScript single-backslash escapes (for example, `/\\d+/` in the Kotlin source), not doubled backslashes intended for an ordinary escaped Kotlin string.
- A source review found doubled backslashes in the injected regex literals for JSON detection, SKU IDs, stock and product-path parsing. In particular, the product-path regex could make the entire injected script fail to parse, preventing panel setup and the button listener from running. Those regexes were corrected in commit `624ad0dba4d4d268d001a91d850d282086212ed5`.
- The click handler now attempts the observed `/imagesearch/similarpop.html` route with the selected image and productId even when SKU is not exposed. It omits skuId rather than fabricating one. This is a route attempt only; AliExpress may still require a valid SKU/session and it does not implement the MTop results API.
- The panel's thumbnail list is explicitly a set of images collected from the current product page. It is not a list of similar-product search results. Real results require the authenticated MTop request and result renderer described above; do not label gallery thumbnails as search results.
- Build verification for the regex correction is tracked in GitHub Actions run 46857624049.


## Additional exact MTop transport structure recovered from Nezzer_18 (2026-12-02)

The decompiled source repository contains the concrete request-wrapper chain used by the image-search data source:

- `ImageSearchDataSourceV3` (`com.alibaba.aliexpress.android.search.image.presenter.b`) extends `ia.a`.
- `ia.a.a()` constructs the outer request map and serializes the search-parameter map into the single outer key `params`: `map.put("params", JSON.toJSONString(map2))`.
- The image-search data source fills that inner map with the image-search scene and device/session context, then page, pageSize, `selectedStyleTab`, `supportNJ`, conditional `dayFloorFatigue`, and conditional `streamId`.
- Its concrete network adapter is `eb.a`, which supplies MTop API `mtop.relationrecommend.aliexpressrecommend.recommend`, version `1.0`, and tag `AeRecommend`.
- The adapter chain wraps the inner parameter map as MTop `data={"params":"{...}"}`; it is **not** a flat JSON object of search parameters. `MtopRequestEncoder` now emits this nested envelope.
- `os_version` and `app_client_v` are added by `zd0.a.a()`. The telemetry `appId=19587` remains only a missing-parameter diagnostic value and is not emitted as a fabricated API credential.

This resolves the request's JSON envelope and adapter identity, but does not recover the live MTop gateway configuration, appKey, timestamp/signature generation, or the required authenticated session/security headers. The app still cannot make a valid signed request without those values. It also does not recover the exact runtime image-search extras passed from the activity into the data source, nor the full AHE rendering implementation.
