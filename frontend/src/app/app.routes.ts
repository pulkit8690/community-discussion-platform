import { Routes } from '@angular/router';

export const routes: Routes = [
  {
    path: '',
    pathMatch: 'full',
    title: 'Home',
    data: { mode: 'home' },
    loadComponent: () => import('./pages/feed/feed-page').then((m) => m.FeedPage),
  },
  {
    path: 'popular',
    title: 'Popular',
    data: { mode: 'popular' },
    loadComponent: () => import('./pages/feed/feed-page').then((m) => m.FeedPage),
  },
  {
    path: 'communities',
    title: 'All communities',
    loadComponent: () => import('./pages/communities/community-list-page').then((m) => m.CommunityListPage),
  },
  {
    path: 'saved',
    title: 'Saved',
    loadComponent: () => import('./pages/saved/saved-page').then((m) => m.SavedPage),
  },
  {
    path: 'u/:username',
    title: 'Profile',
    loadComponent: () => import('./pages/profile/profile-page').then((m) => m.ProfilePage),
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
  {
    path: 'search',
    title: 'Search',
    loadComponent: () => import('./pages/search/search-page').then((m) => m.SearchPage),
  },
  {
    path: 'create-community',
    title: 'Create a community',
    loadComponent: () => import('./pages/create-community/create-community-page').then((m) => m.CreateCommunityPage),
  },
  {
    path: 'c/:slug',
    title: 'Community',
    loadComponent: () => import('./pages/community/community-page').then((m) => m.CommunityPage),
  },
  {
    path: 'c/:slug/admin',
    title: 'Manage community',
    loadComponent: () => import('./pages/admin/admin-page').then((m) => m.AdminPage),
  },
  {
    path: 'posts/:id',
    title: 'Post',
    loadComponent: () => import('./pages/thread/thread-page').then((m) => m.ThreadPage),
  },
  {
    path: '**',
    title: 'Not found',
    loadComponent: () => import('./pages/placeholders/not-found-page').then((m) => m.NotFoundPage),
  },
];
