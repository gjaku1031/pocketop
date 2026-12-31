#version 450
// 화면을 꼭 반으로 가르는 삼각형: 왼쪽 아래 절반
const vec2 corner[3] = vec2[](vec2(-1.0, -1.0), vec2(-1.0, 1.0), vec2(1.0, 1.0));
void main() { gl_Position = vec4(corner[gl_VertexIndex], 0.0, 1.0); }
