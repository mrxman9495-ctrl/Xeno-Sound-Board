/* XENO tinymix - minimal ALSA mixer tool (original, MIT-style).
   Usage: xeno_tinymix [card]            list controls
          xeno_tinymix [card] <id> <val> set int/bool/enum control
   Talks to /dev/snd/controlC<card> via ALSA ioctls; needs root on Android. */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <fcntl.h>
#include <unistd.h>
#include <sys/ioctl.h>
#include <sound/asound.h>

int main(int argc, char **argv) {
    int card = argc > 1 ? atoi(argv[1]) : 0;
    char path[64]; snprintf(path, sizeof path, "/dev/snd/controlC%d", card);
    int fd = open(path, O_RDWR);
    if (fd < 0) { perror(path); return 1; }
    struct snd_ctl_card_info info; memset(&info, 0, sizeof info);
    if (ioctl(fd, SNDRV_CTL_IOCTL_CARD_INFO, &info) == 0)
        printf("Card %d: %s (%s)\n", card, info.name, info.longname);
    struct snd_ctl_elem_list list; memset(&list, 0, sizeof list);
    if (ioctl(fd, SNDRV_CTL_IOCTL_ELEM_LIST, &list) < 0) { perror("ELEM_LIST"); return 1; }
    unsigned count = list.count;
    struct snd_ctl_elem_id *ids = calloc(count ? count : 1, sizeof *ids);
    list.space = count; list.pids = ids;
    if (ioctl(fd, SNDRV_CTL_IOCTL_ELEM_LIST, &list) < 0) { perror("ELEM_LIST2"); return 1; }
    for (unsigned i = 0; i < count; i++) {
        struct snd_ctl_elem_info ei; memset(&ei, 0, sizeof ei); ei.id = ids[i];
        if (ioctl(fd, SNDRV_CTL_IOCTL_ELEM_INFO, &ei) < 0) continue;
        struct snd_ctl_elem_value ev; memset(&ev, 0, sizeof ev); ev.id = ids[i];
        ioctl(fd, SNDRV_CTL_IOCTL_ELEM_READ, &ev);
        if (argc > 3 && (unsigned)atoi(argv[2]) == i) {
            long v = atol(argv[3]);
            for (unsigned c = 0; c < ei.count && c < 128; c++) {
                if (ei.type == SNDRV_CTL_ELEM_TYPE_INTEGER) ev.value.integer.value[c] = v;
                else if (ei.type == SNDRV_CTL_ELEM_TYPE_BOOLEAN) ev.value.integer.value[c] = v ? 1 : 0;
                else if (ei.type == SNDRV_CTL_ELEM_TYPE_ENUMERATED) ev.value.enumerated.item[c] = (unsigned)v;
            }
            if (ioctl(fd, SNDRV_CTL_IOCTL_ELEM_WRITE, &ev) < 0) { perror("ELEM_WRITE"); return 1; }
            printf("set #%u %s = %ld\n", i, ids[i].name, v);
            return 0;
        }
        printf("#%u %s type=%d count=%u", i, ids[i].name, ei.type, ei.count);
        if (ei.type == SNDRV_CTL_ELEM_TYPE_INTEGER || ei.type == SNDRV_CTL_ELEM_TYPE_BOOLEAN)
            printf(" value=%ld", ev.value.integer.value[0]);
        else if (ei.type == SNDRV_CTL_ELEM_TYPE_ENUMERATED)
            printf(" item=%u/%u", ev.value.enumerated.item[0], ei.value.enumerated.items);
        printf("\n");
    }
    close(fd); free(ids);
    return 0;
}
