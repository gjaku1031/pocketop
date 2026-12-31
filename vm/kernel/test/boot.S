/* crosvm 이 하는 것처럼 x0 = 장치 표, x1..x3 = 0 으로 두고 커널로 뛴다 */
	ldr	x0, =FDT
	mov	x1, xzr
	mov	x2, xzr
	mov	x3, xzr
	ldr	x4, =KERNEL
	br	x4
