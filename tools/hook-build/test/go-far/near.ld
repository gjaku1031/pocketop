/* far.S 를 작은 Go 프로그램 대역으로: far.ld 와 같되 150 MB 의 .text.pad 를 버린다. 코드와 데이터 사이의 파일 빈틈이
   넣는 코드(gosys)의 자리다 (gosys-far-test.sh 가 그 앞에 다른 데이터를 써 본다). */
ENTRY(_start)
PHDRS {
  text PT_LOAD FLAGS(5);
  note PT_NOTE FLAGS(4);
  data PT_LOAD FLAGS(6);
}
SECTIONS {
  . = 0x10000;
  .note.standin : { *(.note.standin) } :text :note
  .text : { *(.text.start) *(.text.sys) } :text
  . = ALIGN(0x10000) + 0x10000;
  .go.buildinfo : { *(.go.buildinfo) } :data
  .data : { *(.data) } :data
  /DISCARD/ : { *(.text.pad) *(.note.gnu*) *(.note.GNU-stack) *(.comment) *(.eh_frame*) *(.bss) }
}
