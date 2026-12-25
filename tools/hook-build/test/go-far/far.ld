ENTRY(_start)
PHDRS {
  text PT_LOAD FLAGS(5);
  note PT_NOTE FLAGS(4);
  data PT_LOAD FLAGS(6);
}
SECTIONS {
  . = 0x10000;
  .note.standin : { *(.note.standin) } :text :note
  .text : { *(.text.start) *(.text.sys) *(.text.pad) } :text
  . = ALIGN(0x10000) + 0x10000;
  .go.buildinfo : { *(.go.buildinfo) } :data
  .data : { *(.data) } :data
  /DISCARD/ : { *(.note.gnu*) *(.note.GNU-stack) *(.comment) *(.eh_frame*) *(.bss) }
}
