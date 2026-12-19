<template>
  <svg viewBox="0 0 560 500" fill="none" aria-hidden="true" class="stack-art">
    <defs>
      <linearGradient id="glass" x2=".9" y2="1">
        <stop stop-color="#fff"/><stop offset=".55" stop-color="#e2eeff"/><stop offset="1" stop-color="#accaff"/>
      </linearGradient>
      <linearGradient id="blue" x2=".85" y2="1">
        <stop stop-color="#8cc7ff"/><stop offset=".42" stop-color="#4389ff"/><stop offset="1" stop-color="#1949e9"/>
      </linearGradient>
      <linearGradient id="edge">
        <stop stop-color="#95baff"/><stop offset=".48" stop-color="#eff7ff"/>
        <stop offset=".52" stop-color="#9bbfff"/><stop offset="1" stop-color="#568cff"/>
      </linearGradient>
      <filter id="shadow" x="-50%" y="-70%" width="200%" height="260%">
        <feGaussianBlur stdDeviation="16"/>
      </filter>
      <path id="tile" d="M-162 -9 -18 -87Q0 -96 18 -87L162 -9Q179 0 162 9L18 87Q0 96 -18 87L-162 9Q-179 0 -162 -9Z"/>
      <path id="rim" d="M-170.5 0v14q0 5 8.5 9L-18 101Q0 110 18 101L162 23q8.5 -4 8.5 -9V0Z"/>
      <g id="plate" stroke="#729ff5">
        <use href="#rim" fill="url(#edge)"/>
        <use href="#tile" fill="url(#glass)"/>
        <use href="#tile" transform="scale(.94)" stroke="white" stroke-width="2"/>
      </g>
      <g id="wire" stroke="#8baef2">
        <path d="M0 0 74 40h62l63 34M46 12l36 19h62l29 16M119 51l46 25"/>
        <g fill="#f7fbff" stroke-width="2">
          <circle cx="199" cy="74" r="4"/><circle cx="173" cy="47" r="3"/><circle cx="165" cy="76" r="3"/>
        </g>
      </g>
    </defs>
    <g transform="translate(280 245)">
      <g stroke="#abc3ef" stroke-dasharray="4 5">
        <path d="M-238 -132 238 132M-238 132 238 -132M0 -218V225M-171 -128V128M171 -128V128"/>
        <use href="#tile" transform="translate(0 89) scale(1.29)"/>
      </g>
      <use href="#wire" transform="translate(54 111)"/>
      <use href="#wire" transform="translate(-54 111) scale(-1 1)"/>
      <use href="#wire" transform="translate(54 -85) scale(1 -1)"/>
      <use href="#wire" transform="translate(-54 -85) scale(-1)"/>
      <use href="#tile" y="125" fill="#356de3" opacity=".32" filter="url(#shadow)"/>
      <use href="#plate" y="87"/>
      <g stroke="#6394ee">
        <path v-for="n in 9" :key="n" :d="'M'+(-130+n*14)+' '+(88+n*7.5)+'l125 -68'"/>
      </g>
      <use href="#tile" transform="translate(0 70) scale(.82)" fill="#376ee5" opacity=".45" filter="url(#shadow)"/>
      <use href="#plate" opacity=".94"/>
      <g fill="#3265ea">
        <circle v-for="n in 5" :key="n" :cx="105+n*9" :cy="51-n*4.9" r="2.3"/>
      </g>
      <use href="#tile" transform="translate(0 -15) scale(.83)" fill="#2451cf" opacity=".54" filter="url(#shadow)"/>
      <g transform="translate(0 -87)">
        <use href="#rim" fill="#153ed3" stroke="#103bc0"/>
        <use href="#tile" fill="url(#blue)" stroke="#2764f3"/>
        <use href="#tile" transform="scale(.95)" stroke="white" opacity=".42"/>
        <g stroke="white" stroke-linejoin="round" stroke-linecap="round" stroke-width="7">
          <path d="M0 -39 59 -8 0 23 -59 -8Z" fill="#fff"/>
          <path d="M-59 9 0 40 59 9"/>
        </g>
      </g>
      <g v-for="x in [-209,209]" :key="x" stroke="#7098df" stroke-width="1.5">
        <path v-for="y in [-183,190]" :key="y" :transform="'translate('+x+' '+y+')'" d="M-6 0H6M0 -6V6"/>
      </g>
    </g>
  </svg>
</template>
