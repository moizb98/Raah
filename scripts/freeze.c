/* Stops all writing to a folder's storage for some seconds, as a slow or worn storage does. Usage: freeze <folder> <seconds> */
/* Only for the simulated unit. Without any library, so that it runs on Android as it is. */
static int call(int n, int a, int b, int c) { int r; __asm__ volatile("int $0x80" : "=a"(r) : "a"(n), "b"(a), "c"(b), "d"(c) : "memory"); return r; }
__attribute__((used)) static void go(int *sp) {
    char **v = (char **)(sp + 1);
    int seconds = 0, fd, r;
    if (*sp < 3) call(1, 2, 0, 0);
    for (char *p = v[2]; *p; p++) seconds = seconds * 10 + *p - '0';
    fd = call(5, (int)v[1], 0, 0);
    r = call(54, fd, (int)0xC0045877, 0);            /* FIFREEZE */
    int t[2] = { seconds, 0 };
    call(162, (int)t, 0, 0);                         /* nanosleep */
    call(54, fd, (int)0xC0045878, 0);                /* FITHAW */
    call(1, r == 0 ? 0 : 1, 0, 0);
}
__asm__(".globl _start\n_start: mov %esp, %eax\n push %eax\n call go\n");
