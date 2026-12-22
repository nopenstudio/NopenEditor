#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include "utf8proc.h"

int nopen_unicode_nfc(const uint8_t *input, int input_size, uint8_t *output, int capacity) {
    uint8_t *normalized = NULL;
    utf8proc_ssize_t count = utf8proc_map(input, input_size, &normalized,
                                         UTF8PROC_STABLE | UTF8PROC_COMPOSE);
    if (count >= 0 && count <= capacity) memcpy(output, normalized, (size_t)count);
    free(normalized);
    return (int)count;
}
