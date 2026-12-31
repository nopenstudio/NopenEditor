#include "nopenui/document.h"
#include "napp_native.h"
#include "nopen_embed.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define CHECK(ok) do { if (!(ok)) { fprintf(stderr, "%s:%d %s\n", __FILE__, __LINE__, #ok); exit(1); } } while (0)

static unsigned notifications;

static np_status reply(np_context *ctx, const np_api_v1 *api, const np_call_v1 *call)
{
    (void)call;
    np_token result;
    np_status status = api->scalar(ctx, NP_TAG_INT, 1, &result);
    return status == NP_OK ? api->emit(ctx, result) : status;
}

static np_status post_notification(np_context *ctx, const np_api_v1 *api, const np_call_v1 *call)
{
    notifications++;
    return reply(ctx, api, call);
}

#define clear_notification reply
#define read_private reply
#define write_private reply
#include "android_host_manifest.h"

static bool setup(nopen_runtime_t *runtime, void *context)
{
    (void)context;
    static const np_module_v1 module = {
        sizeof(np_module_v1), 1, 1, sizeof(android_exports) / sizeof(*android_exports),
        android_manifest, sizeof(android_manifest), android_exports
    };
    return nopen_embed_allow_policy(runtime, "android", "bildirim", 1) &&
        nopen_embed_register_native(runtime, "nopen.android", &module, NULL);
}

static nui_document_package read_package(const char *path)
{
    FILE *file = fopen(path, "rb");
    CHECK(file && fseek(file, 0, SEEK_END) == 0);
    long length = ftell(file);
    CHECK(length > 0 && fseek(file, 0, SEEK_SET) == 0);
    uint8_t *bytes = malloc((size_t)length);
    CHECK(bytes && fread(bytes, 1, (size_t)length, file) == (size_t)length && fclose(file) == 0);
    return (nui_document_package){bytes, (size_t)length};
}

struct search { const char *title; nui_rect bounds; };

static void find(void *user, const nui_paint_item *item)
{
    struct search *search = user;
    if (item->text_bytes == strlen(search->title) && !memcmp(item->text, search->title, item->text_bytes))
        search->bounds = item->bounds;
}

int main(int argc, char **argv)
{
    CHECK(argc == 5 || argc == 6);
    nui_document_package app = read_package(argv[1]);
    nui_document_package libraries[2] = {read_package(argv[4]), {0}};
    if (argc == 6) libraries[1] = read_package(argv[5]);
    nui_document *document = NULL;
    char diagnostic[512] = {0};
    nui_status status = nui_document_open_hosted(app, libraries, (size_t)argc - 4, setup, NULL,
                                                &document, diagnostic, sizeof(diagnostic));
    if (status != NUI_OK) fprintf(stderr, "%s\n", diagnostic);
    CHECK(status == NUI_OK && nui_document_resize(document, 430, 760, 1) == NUI_OK);
    struct search button = {.title = argv[2]};
    nui_context *ui = nui_document_ui(document);
    CHECK(nui_visit(ui, find, &button) == NUI_OK && button.bounds.width > 0);
    nui_input pointer = {.action = NUI_POINTER_DOWN, .x = button.bounds.x + button.bounds.width / 2,
                        .y = button.bounds.y + button.bounds.height / 2};
    CHECK(nui_document_input(document, &pointer) == NUI_OK);
    pointer.action = NUI_POINTER_UP;
    status = nui_document_input(document, &pointer);
    if (status != NUI_OK) fprintf(stderr, "%s\n", nui_document_error(document));
    CHECK(status == NUI_OK);
    struct search changed = {.title = argv[3]};
    CHECK(nui_visit(ui, find, &changed) == NUI_OK && changed.bounds.width > 0);
    CHECK(notifications == (unsigned)(argc == 6));
    nui_document_close(document);
    free((void *)app.bytes);
    free((void *)libraries[0].bytes);
    free((void *)libraries[1].bytes);
    return 0;
}
