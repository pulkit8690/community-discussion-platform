import { Routes } from '@angular/router';

export const routes: Routes = [
  {
    path: '',
    pathMatch: 'full',
    title: 'Communities',
    loadComponent: () => import('./pages/communities/community-list-page').then((m) => m.CommunityListPage),
  },
  {
    path: 'login',
    title: 'Log in',
    loadComponent: () => import('./pages/login/login-page').then((m) => m.LoginPage),
  },
  {
    path: 'register',
    title: 'Create an account',
    loadComponent: () => import('./pages/register/register-page').then((m) => m.RegisterPage),
  },
  // placeholders for the next checkpoint (feed and thread)
  {
    path: 'c/:slug',
    title: 'Community',
    loadComponent: () => import('./pages/placeholders/community-page').then((m) => m.CommunityPage),
  },
  {
    path: 'posts/:id',
    title: 'Post',
    loadComponent: () => import('./pages/placeholders/post-page').then((m) => m.PostPage),
  },
  {
    path: '**',
    title: 'Not found',
    loadComponent: () => import('./pages/placeholders/not-found-page').then((m) => m.NotFoundPage),
  },
];
